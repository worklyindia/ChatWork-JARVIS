#!/usr/bin/env python3
"""Workly JARVIS trusted PC MCP agent (Python standard library only).

Exposes a deliberately small MCP Streamable-HTTP surface. It does not provide
remote shell, arbitrary file access, arbitrary command execution, or desktop
streaming. Bind to loopback behind a trusted HTTPS reverse proxy, or use a
certificate trusted by the Android device.
"""
from __future__ import annotations

import argparse
import json
import os
import platform
import secrets
import shutil
import sys
import sqlite3
import ssl
import subprocess
import threading
import time
import urllib.parse
import webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any

PROTOCOL_VERSION = "2025-03-26"
MAX_BODY = 64 * 1024
MAX_TEXT = 8_000


def text_result(value: Any, is_error: bool = False) -> dict[str, Any]:
    raw = json.dumps(value, ensure_ascii=False, separators=(",", ":"))
    return {"content": [{"type": "text", "text": raw[:MAX_TEXT]}], "isError": is_error}


class Agent:
    def __init__(self, config: dict[str, Any]):
        self.config = config
        self.sessions: dict[str, float] = {}
        self.lock = threading.Lock()
        self.apps = config.get("apps", {})
        # Persistent memory is private to this PC; no cloud/database sync.
        memory_dir = Path.home() / ".workly-jarvis"
        memory_dir.mkdir(parents=True, exist_ok=True)
        self.memory_db = memory_dir / "memory.sqlite3"
        with sqlite3.connect(self.memory_db) as db:
            db.execute("""CREATE TABLE IF NOT EXISTS memories (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                content TEXT NOT NULL,
                created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
            )""")
        if not isinstance(self.apps, dict) or len(self.apps) > 50:
            raise ValueError("config.apps must be an object with at most 50 entries")
        for name, argv in self.apps.items():
            if not isinstance(name, str) or not name or len(name) > 64:
                raise ValueError("Invalid configured app name")
            if not isinstance(argv, list) or not argv or len(argv) > 16:
                raise ValueError(f"App {name!r} must map to a non-empty argv array")
            if not all(isinstance(part, str) and part and len(part) <= 512 for part in argv):
                raise ValueError(f"App {name!r} has invalid argv")
            if any(part in {"sh", "bash", "cmd", "powershell", "pwsh"} for part in argv[:1]):
                raise ValueError("Shell launchers are not accepted in app mappings")

    @staticmethod
    def tools() -> list[dict[str, Any]]:
        obj = {"type": "object", "properties": {}, "additionalProperties": False}
        return [
            {"name": "pc.get_status", "description": "Read OS, host, uptime and PC agent health.",
             "inputSchema": obj, "annotations": {"readOnlyHint": True}},
            {"name": "pc.discover_apps", "description": "Discover installed desktop app display names from standard OS application menus. Does not launch apps or expose file paths.",
             "inputSchema": {"type": "object", "properties": {"limit": {"type": "integer", "minimum": 1, "maximum": 100}}, "additionalProperties": False},
             "annotations": {"readOnlyHint": True}},
            {"name": "pc.list_processes", "description": "List a bounded set of process names and PIDs. Avoid exposing command-line arguments.",
             "inputSchema": {"type": "object", "properties": {"limit": {"type": "integer", "minimum": 1, "maximum": 40}}, "additionalProperties": False},
             "annotations": {"readOnlyHint": True}},
            {"name": "pc.open_url", "description": "Open one http(s) URL in the default browser.",
             "inputSchema": {"type": "object", "properties": {"url": {"type": "string", "minLength": 8, "maxLength": 2048}}, "required": ["url"], "additionalProperties": False},
             "annotations": {"readOnlyHint": False, "destructiveHint": False, "idempotentHint": False}},
            {"name": "pc.open_app", "description": "Launch an administrator-configured application by its exact configured name; no arbitrary command arguments.",
             "inputSchema": {"type": "object", "properties": {"app": {"type": "string", "minLength": 1, "maxLength": 64}}, "required": ["app"], "additionalProperties": False},
             "annotations": {"readOnlyHint": False, "destructiveHint": False, "idempotentHint": False}},
            {"name": "pc.lock_screen", "description": "Lock the current PC session.",
             "inputSchema": obj, "annotations": {"readOnlyHint": False, "destructiveHint": False, "idempotentHint": True}},
            {"name": "pc.set_volume", "description": "Set the default system output volume to a percentage (0..100).",
             "inputSchema": {"type": "object", "properties": {"percent": {"type": "integer", "minimum": 0, "maximum": 100}}, "required": ["percent"], "additionalProperties": False},
             "annotations": {"readOnlyHint": False, "destructiveHint": False, "idempotentHint": True}},
            {"name": "pc.set_brightness", "description": "Set display brightness to a percentage where the OS and hardware expose a supported control.",
             "inputSchema": {"type": "object", "properties": {"percent": {"type": "integer", "minimum": 0, "maximum": 100}}, "required": ["percent"], "additionalProperties": False},
             "annotations": {"readOnlyHint": False, "destructiveHint": False, "idempotentHint": True}},
            {"name": "pc.memory_save", "description": "Save a user-approved memory in this PC's local SQLite database only.",
             "inputSchema": {"type": "object", "properties": {"content": {"type": "string", "minLength": 1, "maxLength": 4000}}, "required": ["content"], "additionalProperties": False},
             "annotations": {"readOnlyHint": False, "destructiveHint": False, "idempotentHint": False}},
            {"name": "pc.memory_recall", "description": "Search this PC's private local JARVIS memories.",
             "inputSchema": {"type": "object", "properties": {"query": {"type": "string", "minLength": 1, "maxLength": 500}, "limit": {"type": "integer", "minimum": 1, "maximum": 30}}, "required": ["query"], "additionalProperties": False},
             "annotations": {"readOnlyHint": True}},
            {"name": "pc.memory_list", "description": "List saved memories from this PC's local database.",
             "inputSchema": {"type": "object", "properties": {"limit": {"type": "integer", "minimum": 1, "maximum": 100}}, "additionalProperties": False},
             "annotations": {"readOnlyHint": True}},
            {"name": "pc.memory_forget", "description": "Delete one local memory when explicitly requested.",
             "inputSchema": {"type": "object", "properties": {"memory_id": {"type": "integer", "minimum": 1}}, "required": ["memory_id"], "additionalProperties": False},
             "annotations": {"readOnlyHint": False, "destructiveHint": True, "idempotentHint": True}},
        ]

    def call(self, name: str, args: dict[str, Any]) -> dict[str, Any]:
        if name == "pc.get_status":
            home_disk = None
            try:
                usage = shutil.disk_usage(Path.home())
                home_disk = {"total_bytes": usage.total, "free_bytes": usage.free}
            except OSError:
                pass
            memory = None
            if Path("/proc/meminfo").is_file():
                try:
                    mem = {}
                    for line in Path("/proc/meminfo").read_text(encoding="ascii", errors="replace").splitlines():
                        key, _, raw = line.partition(":")
                        value = raw.strip().split()
                        if value and value[0].isdigit():
                            mem[key] = int(value[0]) * 1024
                    memory = {"total_bytes": mem.get("MemTotal"), "available_bytes": mem.get("MemAvailable")}
                except OSError:
                    memory = None
            uptime = None
            if Path("/proc/uptime").is_file():
                try:
                    uptime = int(float(Path("/proc/uptime").read_text(encoding="ascii").split()[0]))
                except (OSError, ValueError, IndexError):
                    uptime = None
            return text_result({
                "ok": True, "os": platform.platform(), "os_name": platform.system(),
                "os_release": platform.release(), "hostname": platform.node(),
                "architecture": platform.machine(), "logical_cpu_count": os.cpu_count(),
                "python": platform.python_version(), "python_implementation": platform.python_implementation(),
                "agent": "workly-jarvis-pc/1.0", "uptime_seconds": uptime,
                "home_disk": home_disk, "memory": memory,
                "capability_notes": [
                    "Memory metrics are reported only when the OS exposes /proc/meminfo.",
                    "Disk metrics describe the home-directory filesystem.",
                    "No files, command-line arguments, credentials or private application data are enumerated."
                ]
            })
        if name == "pc.discover_apps":
            limit = args.get("limit", 60)
            if not isinstance(limit, int) or isinstance(limit, bool) or not 1 <= limit <= 100:
                return text_result("limit must be 1..100", True)
            try:
                names: set[str] = set()
                if os.name == "nt":
                    roots = [
                        Path(os.environ.get("ProgramData", "C:/ProgramData")) / "Microsoft/Windows/Start Menu/Programs",
                        Path(os.environ.get("APPDATA", "")) / "Microsoft/Windows/Start Menu/Programs",
                    ]
                    for root in roots:
                        if root.is_dir():
                            for item in root.rglob("*.lnk"):
                                if item.is_file():
                                    names.add(item.stem[:100])
                                if len(names) >= limit * 3:
                                    break
                elif platform.system() == "Darwin":
                    roots = [Path("/Applications"), Path.home() / "Applications"]
                    for root in roots:
                        if root.is_dir():
                            for item in root.iterdir():
                                if item.is_dir() and item.name.endswith(".app"):
                                    names.add(item.name[:-4][:100])
                                if len(names) >= limit * 3:
                                    break
                else:
                    roots = [
                        Path("/usr/share/applications"),
                        Path("/usr/local/share/applications"),
                        Path.home() / ".local/share/applications",
                    ]
                    for root in roots:
                        if root.is_dir():
                            for item in root.glob("*.desktop"):
                                try:
                                    content = item.read_text(encoding="utf-8", errors="replace")
                                    if "NoDisplay=true" in content or "Hidden=true" in content:
                                        continue
                                    display = next((line.split("=", 1)[1].strip() for line in content.splitlines()
                                                    if line.startswith("Name=")), "")
                                    if display and len(display) <= 100:
                                        names.add(display)
                                except OSError:
                                    continue
                                if len(names) >= limit * 3:
                                    break
                ordered = sorted(names, key=str.casefold)[:limit]
                return text_result({"apps": ordered, "count": len(ordered),
                                    "launch_policy": "Only exact administrator-allow-listed app names can be launched.",
                                    "discovery": "standard application menus; may omit portable or per-user apps"})
            except (OSError, PermissionError) as exc:
                return text_result(f"App discovery unavailable: {type(exc).__name__}", True)
        if name == "pc.list_processes":
            limit = args.get("limit", 20)
            if not isinstance(limit, int) or isinstance(limit, bool) or not 1 <= limit <= 40:
                return text_result("limit must be 1..40", True)
            try:
                if os.name == "nt":
                    output = subprocess.run(["tasklist", "/FO", "CSV", "/NH"], capture_output=True,
                                             text=True, timeout=5, check=True).stdout.splitlines()
                    rows = [{"process": line.split('","', 1)[0].lstrip('"'),
                             "pid": line.split('","')[1] if '","' in line else ""} for line in output[:limit]]
                elif Path("/proc").is_dir():
                    rows = []
                    for item in Path("/proc").iterdir():
                        if item.name.isdigit():
                            try:
                                rows.append({"pid": int(item.name), "process": (item / "comm").read_text().strip()[:128]})
                            except (OSError, ValueError):
                                pass
                            if len(rows) >= limit:
                                break
                else:
                    output = subprocess.run(["ps", "-axo", "pid=,comm="], capture_output=True,
                                             text=True, timeout=5, check=True).stdout.splitlines()
                    rows = [{"pid": line.strip().split(None, 1)[0],
                             "process": line.strip().split(None, 1)[1][:128] if len(line.strip().split(None, 1)) > 1 else ""}
                            for line in output[:limit]]
                return text_result({"processes": rows[:limit]})
            except (OSError, subprocess.SubprocessError) as exc:
                return text_result(f"Process listing unavailable: {type(exc).__name__}", True)
        if name == "pc.open_url":
            value = args.get("url")
            parsed = urllib.parse.urlparse(value if isinstance(value, str) else "")
            if parsed.scheme not in {"http", "https"} or not parsed.netloc or parsed.username or parsed.password:
                return text_result("Only credential-free http(s) URLs are allowed.", True)
            try:
                opened = webbrowser.open(value, new=2, autoraise=False)
                return text_result({"accepted": bool(opened), "host": parsed.hostname})
            except Exception as exc:
                return text_result(f"Browser launch failed: {type(exc).__name__}", True)
        if name == "pc.open_app":
            app = args.get("app")
            argv = self.apps.get(app) if isinstance(app, str) else None
            if not argv:
                return text_result("App is not in the PC administrator's configured allow-list.", True)
            try:
                subprocess.Popen(argv, shell=False, stdin=subprocess.DEVNULL,
                                 stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                                 close_fds=(os.name != "nt"))
                return text_result({"accepted": True, "app": app})
            except OSError as exc:
                return text_result(f"Could not launch configured app: {type(exc).__name__}", True)
        if name == "pc.memory_save":
            content = args.get("content")
            if not isinstance(content, str) or not content.strip() or len(content) > 4000:
                return text_result("content must contain 1..4000 characters", True)
            with sqlite3.connect(self.memory_db) as db:
                existing = db.execute("SELECT id FROM memories WHERE lower(content)=lower(?)", (content.strip(),)).fetchone()
                if existing:
                    db.execute("UPDATE memories SET updated_at=CURRENT_TIMESTAMP WHERE id=?", (existing[0],))
                    return text_result({"saved": True, "memory_id": existing[0], "duplicate": True, "storage": "this_pc_only"})
                cursor = db.execute("INSERT INTO memories(content) VALUES (?)", (content.strip(),))
                return text_result({"saved": True, "memory_id": cursor.lastrowid, "storage": "this_pc_only"})
        if name == "pc.memory_recall":
            query, limit = args.get("query"), args.get("limit", 10)
            if not isinstance(query, str) or not query.strip() or not isinstance(limit, int) or isinstance(limit, bool) or not 1 <= limit <= 30:
                return text_result("query and limit are invalid", True)
            terms = [term for term in query.lower().split() if len(term) > 1][:8]
            if not terms:
                return text_result({"memories": []})
            where = " OR ".join("lower(content) LIKE ?" for _ in terms)
            params = [f"%{term}%" for term in terms] + [limit]
            with sqlite3.connect(self.memory_db) as db:
                db.row_factory = sqlite3.Row
                rows = db.execute(f"SELECT id,content,created_at FROM memories WHERE {where} ORDER BY updated_at DESC,id DESC LIMIT ?", params).fetchall()
            return text_result({"memories": [dict(row) for row in rows], "storage": "this_pc_only"})
        if name == "pc.memory_list":
            limit = args.get("limit", 50)
            if not isinstance(limit, int) or isinstance(limit, bool) or not 1 <= limit <= 100:
                return text_result("limit must be 1..100", True)
            with sqlite3.connect(self.memory_db) as db:
                db.row_factory = sqlite3.Row
                rows = db.execute("SELECT id,content,created_at FROM memories ORDER BY id DESC LIMIT ?", (limit,)).fetchall()
                count = db.execute("SELECT COUNT(*) FROM memories").fetchone()[0]
            return text_result({"total": count, "memories": [dict(row) for row in rows], "storage": "this_pc_only"})
        if name == "pc.memory_forget":
            memory_id = args.get("memory_id")
            if not isinstance(memory_id, int) or isinstance(memory_id, bool) or memory_id < 1:
                return text_result("memory_id must be a positive integer", True)
            with sqlite3.connect(self.memory_db) as db:
                cursor = db.execute("DELETE FROM memories WHERE id=?", (memory_id,))
            return text_result({"deleted": cursor.rowcount == 1, "memory_id": memory_id, "storage": "this_pc_only"})
        if name in {"pc.set_volume", "pc.set_brightness"}:
            percent = args.get("percent")
            if not isinstance(percent, int) or isinstance(percent, bool) or not 0 <= percent <= 100:
                return text_result("percent must be an integer from 0 to 100", True)
            try:
                if name == "pc.set_volume":
                    if os.name == "nt":
                        import ctypes
                        scalar = int(0xFFFF * percent / 100)
                        packed = scalar | (scalar << 16)
                        if ctypes.windll.winmm.waveOutSetVolume(0, packed) != 0:
                            raise OSError("Windows audio API rejected volume change")
                    elif platform.system() == "Darwin":
                        subprocess.run(["osascript", "-e", "set volume output volume " + str(percent)], timeout=5, check=True, shell=False, capture_output=True)
                    else:
                        wpctl, pactl = shutil.which("wpctl"), shutil.which("pactl")
                        if wpctl:
                            subprocess.run([wpctl, "set-volume", "@DEFAULT_AUDIO_SINK@", f"{percent / 100:.2f}"], timeout=5, check=True, shell=False, capture_output=True)
                        elif pactl:
                            subprocess.run([pactl, "set-sink-volume", "@DEFAULT_SINK@", f"{percent}%"], timeout=5, check=True, shell=False, capture_output=True)
                        else:
                            return text_result("No supported Linux audio control found (wpctl/pactl).", True)
                else:
                    if os.name == "nt":
                        script = ("$m=Get-CimInstance -Namespace root/WMI -ClassName WmiMonitorBrightnessMethods -ErrorAction Stop; "
                                  "if(-not $m){throw 'No supported brightness controller'}; "
                                  f"$m | ForEach-Object {{ Invoke-CimMethod -InputObject $_ -MethodName WmiSetBrightness -Arguments @{{Timeout=1;Brightness={percent}}} -ErrorAction Stop | Out-Null }}")
                        subprocess.run(["powershell.exe", "-NoProfile", "-NonInteractive", "-Command", script], timeout=10, check=True, shell=False, capture_output=True)
                    elif platform.system() == "Linux":
                        brightnessctl = shutil.which("brightnessctl")
                        if not brightnessctl:
                            return text_result("No supported Linux brightness controller found (brightnessctl).", True)
                        subprocess.run([brightnessctl, "set", f"{percent}%"], timeout=8, check=True, shell=False, capture_output=True)
                    else:
                        return text_result("macOS does not expose a supported generic brightness API to this agent.", True)
                return text_result({"accepted": True, "action": name, "percent": percent, "note": "Verify the actual device level; hardware may clamp the requested value."})
            except (OSError, subprocess.SubprocessError) as exc:
                return text_result(f"System control failed: {type(exc).__name__}", True)
        if name == "pc.lock_screen":
            try:
                if os.name == "nt":
                    import ctypes
                    if not ctypes.windll.user32.LockWorkStation():
                        raise OSError("LockWorkStation failed")
                elif platform.system() == "Darwin":
                    subprocess.run(["/System/Library/CoreServices/Menu Extras/User.menu/Contents/Resources/CGSession", "-suspend"],
                                   timeout=5, check=True, shell=False)
                else:
                    subprocess.run(["loginctl", "lock-session"], timeout=5, check=True, shell=False)
                return text_result({"accepted": True, "action": "lock_screen"})
            except (OSError, subprocess.SubprocessError) as exc:
                return text_result(f"Lock request failed: {type(exc).__name__}", True)
        return text_result("Unknown tool.", True)


class Handler(BaseHTTPRequestHandler):
    server_version = "WorklyJarvisPC/1.0"

    def log_message(self, fmt: str, *args: Any) -> None:
        # Do not log bearer tokens, request bodies, URLs or tool arguments.
        print(f"[{self.log_date_time_string()}] {self.client_address[0]} {fmt % args}")

    def _send(self, status: int, payload: dict[str, Any] | None, session: str | None = None) -> None:
        body = b"" if payload is None else json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Cache-Control", "no-store")
        self.send_header("Mcp-Protocol-Version", PROTOCOL_VERSION)
        if session:
            self.send_header("Mcp-Session-Id", session)
        if payload is not None:
            self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        if body:
            self.wfile.write(body)

    def do_GET(self) -> None:
        self._send(405, {"error": "POST MCP requests only"})

    def do_POST(self) -> None:
        expected = self.server.bearer_token  # type: ignore[attr-defined]
        auth = self.headers.get("Authorization", "")
        supplied = auth[7:] if auth.startswith("Bearer ") else ""
        if not secrets.compare_digest(supplied, expected):
            self._send(401, {"error": "Unauthorized"})
            return
        if self.path != "/mcp":
            self._send(404, {"error": "Not found"})
            return
        try:
            length = int(self.headers.get("Content-Length", "0"))
            if length <= 0 or length > MAX_BODY:
                self._send(413, {"error": "Request body size invalid"})
                return
            request = json.loads(self.rfile.read(length))
            if not isinstance(request, dict) or request.get("jsonrpc") != "2.0":
                raise ValueError("Invalid JSON-RPC request")
            method, params = request.get("method"), request.get("params") or {}
            request_id = request.get("id")
            agent: Agent = self.server.agent  # type: ignore[attr-defined]
            if method == "notifications/initialized" or method == "notifications/cancelled":
                self._send(202, None)
                return
            if method == "initialize":
                session = secrets.token_urlsafe(24)
                with agent.lock:
                    now = time.monotonic()
                    agent.sessions = {key: created for key, created in agent.sessions.items()
                                      if now - created < 1800}
                    if len(agent.sessions) >= 64:
                        oldest = min(agent.sessions, key=agent.sessions.get)
                        agent.sessions.pop(oldest, None)
                    agent.sessions[session] = now
                self._send(200, {"jsonrpc": "2.0", "id": request_id, "result": {
                    "protocolVersion": PROTOCOL_VERSION,
                    "capabilities": {"tools": {"listChanged": False}},
                    "serverInfo": {"name": "Workly JARVIS PC Agent", "version": "1.0.0"}}}, session)
                return
            session = self.headers.get("Mcp-Session-Id", "")
            with agent.lock:
                created = agent.sessions.get(session)
                valid_session = created is not None and time.monotonic() - created < 1800
                if not valid_session:
                    agent.sessions.pop(session, None)
            if not valid_session:
                self._send(404, {"jsonrpc": "2.0", "id": request_id,
                                 "error": {"code": -32000, "message": "MCP session expired; initialize again"}})
                return
            if method == "tools/list":
                result = {"tools": agent.tools()}
            elif method == "tools/call":
                name = params.get("name")
                args = params.get("arguments", {})
                if not isinstance(name, str) or not isinstance(args, dict):
                    raise ValueError("tools/call requires name and object arguments")
                result = agent.call(name, args)
            else:
                self._send(200, {"jsonrpc": "2.0", "id": request_id,
                                 "error": {"code": -32601, "message": "Method not found"}})
                return
            self._send(200, {"jsonrpc": "2.0", "id": request_id, "result": result}, session)
        except (ValueError, TypeError, json.JSONDecodeError) as exc:
            self._send(400, {"error": str(exc)[:300]})
        except (BrokenPipeError, ConnectionResetError):
            return


def main() -> None:
    parser = argparse.ArgumentParser(description="Trusted Workly JARVIS PC MCP agent")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--cert", required=True, help="TLS certificate PEM")
    parser.add_argument("--key", required=True, help="TLS private key PEM")
    parser.add_argument("--config", default="pc-agent-config.json")
    args = parser.parse_args()
    token = os.environ.get("JARVIS_PC_MCP_TOKEN", "")
    if len(token) < 32:
        raise SystemExit("Set JARVIS_PC_MCP_TOKEN to a random secret of at least 32 characters.")
    config_path = Path(args.config)
    config = json.loads(config_path.read_text(encoding="utf-8")) if config_path.exists() else {"apps": {}}
    server = ThreadingHTTPServer((args.host, args.port), Handler)
    server.daemon_threads = True
    server.agent = Agent(config)  # type: ignore[attr-defined]
    server.bearer_token = token  # type: ignore[attr-defined]
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.minimum_version = ssl.TLSVersion.TLSv1_2
    context.load_cert_chain(args.cert, args.key)
    server.socket = context.wrap_socket(server.socket, server_side=True)
    print(f"Workly JARVIS PC MCP listening at https://{args.host}:{args.port}/mcp")
    print("No remote shell or arbitrary file access is exposed. Keep the token secret.")
    try:
        server.serve_forever(poll_interval=0.5)
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
