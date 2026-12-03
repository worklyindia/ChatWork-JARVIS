# Workly JARVIS PC MCP Agent

Cross-platform PC companion for ChatWork JARVIS. One Python standard-library MCP Streamable HTTP server runs on Windows 10, Windows 11, Linux and macOS. Each person installs and pairs their own PC; credentials and allow-lists stay local to that PC.

| Platform | Installer / launcher | Requirements |
|---|---|---|
| Windows 10 / 11 | `install-windows.ps1`, then `start-windows.ps1` | Python 3.10+, PowerShell 5.1+ |
| Linux | `install-unix.sh`, then `start-unix.sh` | Python 3.10+ |
| macOS | `install-unix.sh`, then `start-unix.sh` | Python 3.10+ |

No pip packages or administrator privileges are required for the agent itself. Linux screen-lock uses `loginctl lock-session`; desktop environments without logind may not support it. macOS lock uses the system CGSession helper where available; OS policies can block it.

## Security boundary
- No remote shell, arbitrary command execution, arbitrary file read/write, keyboard injection, screen capture, or desktop streaming.
- `pc.open_app` launches only exact app names mapped by the PC owner in the local JSON config; argv uses `shell=False`.
- Android must require explicit confirmation for `pc.open_url`, `pc.open_app`, and `pc.lock_screen`.
- Token is stored outside the repo and read from `JARVIS_PC_MCP_TOKEN`; never commit or share it.
- TLS 1.2+ is mandatory. Use a certificate trusted by Android. Never expose the listener directly to the public internet.

## Windows 10 / 11
Open PowerShell in `pc-agent`:
```powershell
Set-ExecutionPolicy -Scope Process Bypass
.\install-windows.ps1
```
Install Tailscale on the PC and Android, sign both into the same private tailnet, then run:
```powershell
tailscale cert <pc-name>.<tailnet-name>.ts.net
.\start-windows.ps1 -Certificate .\<pc-name>.<tailnet-name>.ts.net.crt -PrivateKey .\<pc-name>.<tailnet-name>.ts.net.key
```
Use the exact certificate filenames printed by Tailscale. Restrict inbound TCP 8765 to the Tailscale interface/tailnet ACL. Do not create a public router port-forward.

## Linux
```bash
chmod +x install-unix.sh start-unix.sh
./install-unix.sh
sudo tailscale up
tailscale cert <pc-name>.<tailnet-name>.ts.net
./start-unix.sh --cert ./<pc-name>.<tailnet-name>.ts.net.crt --key ./<pc-name>.<tailnet-name>.ts.net.key
```
Install Tailscale using your distribution's official instructions first.

## macOS
```bash
chmod +x install-unix.sh start-unix.sh
./install-unix.sh
tailscale up
tailscale cert <pc-name>.<tailnet-name>.ts.net
./start-unix.sh --cert ./<pc-name>.<tailnet-name>.ts.net.crt --key ./<pc-name>.<tailnet-name>.ts.net.key
```
Install the official Tailscale app/CLI first. If the CLI is not on PATH, use its documented full path.

## App allow-list
Edit the local `pc-agent-config.json` in the install directory. Use exact executable paths and include only apps the PC owner permits. Example Linux config:
```json
{
  "apps": { "browser": ["/usr/bin/firefox"], "calculator": ["/usr/bin/gnome-calculator"] }
}
```

## Pair in ChatWork Android
Open Assistant Tools → JARVIS MCP Connections → Pair trusted PC MCP server.
- Endpoint: `https://<pc-name>.<tailnet-name>.ts.net:8765/mcp`
- Token: read locally from the installer's token file
- Start with read-only tools `pc.get_status` and `pc.list_processes`

The app must complete MCP initialize and tool discovery before reporting paired. Write tools require exact tool/arguments confirmation. Each user's PC is a separate trust boundary and requires its own pairing and token.

## Available tools
| Tool | Behavior |
|---|---|
| `pc.get_status` | OS/host/agent status |
| `pc.list_processes` | Bounded process names/PIDs; no command-line arguments |
| `pc.open_url` | Open http(s) URL in default browser; confirmation required |
| `pc.open_app` | Launch exact locally allow-listed app; confirmation required |
| `pc.lock_screen` | Lock current session where OS supports it; confirmation required |

This is not a full remote desktop or arbitrary keyboard/mouse controller. Live pairing and OS-specific behavior still require testing on each target machine.

## Verify
```bash
python -m unittest discover -s pc-agent -p 'test_*.py' -v
```
Run as a normal non-admin user. Keep token, config and TLS private key private. Rotate token if either device is lost. Stop with Ctrl+C.