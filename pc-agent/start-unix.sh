#!/usr/bin/env bash
set -euo pipefail
INSTALL_DIR="${JARVIS_PC_AGENT_HOME:-$HOME/.local/share/workly-jarvis-pc}"
CERT=""; KEY=""; PORT="${JARVIS_PC_MCP_PORT:-8765}"
while (($#)); do
  case "$1" in
    --cert) CERT="${2:?missing certificate path}"; shift 2 ;;
    --key) KEY="${2:?missing private key path}"; shift 2 ;;
    --port) PORT="${2:?missing port}"; shift 2 ;;
    *) echo "Unknown argument: $1" >&2; exit 2 ;;
  esac
done
[[ -f "$CERT" && -f "$KEY" ]] || { echo "Provide valid --cert and --key TLS files." >&2; exit 2; }
[[ -f "$INSTALL_DIR/pc-agent-token.txt" ]] || { echo "Run install-unix.sh first." >&2; exit 1; }
export JARVIS_PC_MCP_TOKEN
JARVIS_PC_MCP_TOKEN="$(cat "$INSTALL_DIR/pc-agent-token.txt")"
exec python3 "$INSTALL_DIR/jarvis_pc_mcp_agent.py" --host 0.0.0.0 --port "$PORT" --cert "$CERT" --key "$KEY" --config "$INSTALL_DIR/pc-agent-config.json"