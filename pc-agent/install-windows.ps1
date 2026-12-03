[CmdletBinding()]
param([string]$InstallDir = "$env:LOCALAPPDATA\Workly\JarvisPcAgent")
$ErrorActionPreference = "Stop"
$python = Get-Command py -ErrorAction SilentlyContinue
if ($python) { & py -3.10 --version 2>$null; if ($LASTEXITCODE -eq 0) { $pythonCmd = "py" } }
if (-not $pythonCmd) { $python = Get-Command python -ErrorAction SilentlyContinue; if (-not $python) { throw "Install Python 3.10+ and enable Add Python to PATH." }; $v = & python -c "import sys; print('%d.%d' % sys.version_info[:2])"; $p = $v.Split('.'); if ([int]$p[0] -lt 3 -or ([int]$p[0] -eq 3 -and [int]$p[1] -lt 10)) { throw "Python 3.10+ required; found $v" } }
New-Item -ItemType Directory -Force -Path $InstallDir | Out-Null
Copy-Item (Join-Path $PSScriptRoot "jarvis_pc_mcp_agent.py") (Join-Path $InstallDir "jarvis_pc_mcp_agent.py") -Force
if (-not (Test-Path (Join-Path $InstallDir "pc-agent-config.json"))) { Copy-Item (Join-Path $PSScriptRoot "pc-agent-config.example.json") (Join-Path $InstallDir "pc-agent-config.json") }
$bytes = New-Object byte[] 48; $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create(); try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
$token = [Convert]::ToBase64String($bytes); $tokenPath = Join-Path $InstallDir "pc-agent-token.txt"
[IO.File]::WriteAllText($tokenPath, $token)
$acl = Get-Acl $tokenPath; $acl.SetAccessRuleProtection($true, $false)
$rule = New-Object System.Security.AccessControl.FileSystemAccessRule($env:USERNAME, "Read,Write", "Allow"); $acl.SetAccessRule($rule); Set-Acl $tokenPath $acl
Write-Host "Installed at $InstallDir"
Write-Host "Private token saved to $tokenPath. Keep it secret."
Write-Host "Install Tailscale on PC and Android, sign into the same tailnet, then run: tailscale cert <pc-name>.<tailnet-name>.ts.net"
Write-Host "Start with start-windows.ps1 and the exact certificate/key paths printed by Tailscale."