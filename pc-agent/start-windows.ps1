[CmdletBinding()]
param([string]$InstallDir = "$env:LOCALAPPDATA\Workly\JarvisPcAgent", [string]$Certificate = "", [string]$PrivateKey = "", [int]$Port = 8765)
$ErrorActionPreference = "Stop"
if (-not $Certificate -or -not $PrivateKey) { throw "Supply -Certificate and -PrivateKey from a trusted TLS certificate." }
$tokenPath = Join-Path $InstallDir "pc-agent-token.txt"; if (-not (Test-Path $tokenPath)) { throw "Run install-windows.ps1 first." }
$env:JARVIS_PC_MCP_TOKEN = (Get-Content -Raw $tokenPath).Trim()
Push-Location $InstallDir
try { python .\jarvis_pc_mcp_agent.py --host 0.0.0.0 --port $Port --cert $Certificate --key $PrivateKey --config .\pc-agent-config.json }
finally { Pop-Location; Remove-Item Env:\JARVIS_PC_MCP_TOKEN -ErrorAction SilentlyContinue }