#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
INSTALL_DIR="${JARVIS_PC_AGENT_HOME:-$HOME/.local/share/workly-jarvis-pc}"
PYTHON=""
for candidate in python3.12 python3.11 python3.10 python3; do
  if command -v "$candidate" >/dev/null 2>&1 && "$candidate" -c 'import sys; raise SystemExit(sys.version_info < (3,10))'; then PYTHON="$candidate"; break; fi
done
if [[ -z "$PYTHON" ]]; then echo "Python 3.10+ required. Install it and rerun." >&2; exit 1; fi
mkdir -p "$INSTALL_DIR"; chmod 700 "$INSTALL_DIR"
install -m 600 "$ROOT/jarvis_pc_mcp_agent.py" "$INSTALL_DIR/jarvis_pc_mcp_agent.py"
if [[ ! -f "$INSTALL_DIR/pc-agent-config.json" ]]; then install -m 600 "$ROOT/pc-agent-config.example.json" "$INSTALL_DIR/pc-agent-config.json"; fi
if [[ ! -f "$INSTALL_DIR/pc-agent-token.txt" ]]; then umask 077; "$PYTHON" -c 'import secrets; print(secrets.token_urlsafe(48))' > "$INSTALL_DIR/pc-agent-token.txt"; fi
echo "Installed to: $INSTALL_DIR"
echo "Private token file: $INSTALL_DIR/pc-agent-token.txt"
echo "Install Tailscale on this PC and Android, join the same tailnet, then run tailscale cert <pc-name>.<tailnet-name>.ts.net"
echo "Start with ./start-unix.sh --cert /path/to/cert.crt --key /path/to/cert.key"