# Keeps the option panel alive on a Windows host (pc117), without a service manager.
#
# Windows counterpart of deploy/option-panel-keepalive.sh. The panel is a
# long-running process: a restart drops its warm start, so this script only
# acts when the panel is missing and never stops it. A scheduled task runs it
# every two minutes (see docs/runbooks/option-panel-pc117-deployment.md §6.1).
#
# The panel starts in its own console window. A graceful stop on Windows is
# Ctrl+C in that window: the JVM shutdown hook then saves every chain's centre.
# Closing the window or ending the process in Task Manager skips the hook and
# loses up to five minutes of centre.
#
# To stop the panel for an upgrade without this script starting it again,
# create the pause file first (and delete it afterwards):
#   New-Item -ItemType File <repo>\var\panel-keepalive.paused
#
# Usage:
#   option-panel-keepalive.ps1 -EnvFile D:\quantlink-fin\panel.env
param(
    [string]$EnvFile = $env:QF_PANEL_ENV,
    [string]$Bash = $(if ($env:QF_BASH) { $env:QF_BASH } else { 'C:\Program Files\Git\bin\bash.exe' }),
    [string]$Launcher = $env:QF_PANEL_LAUNCHER
)
$ErrorActionPreference = 'Stop'

$Root = Split-Path -Parent $PSScriptRoot
if (-not $Launcher) { $Launcher = Join-Path $Root 'deploy\run-option-panel.sh' }
$LogDir = Join-Path $env:LOCALAPPDATA 'quantlink-fin'
New-Item -ItemType Directory -Force $LogDir | Out-Null
$KeepaliveLog = Join-Path $LogDir 'option-panel-keepalive.log'
$PanelLog = Join-Path $LogDir 'option-panel.log'
$Paused = Join-Path $Root 'var\panel-keepalive.paused'

function Write-KeepaliveLog([string]$Message) {
    Add-Content -Path $KeepaliveLog -Value ("[keepalive] {0:yyyy-MM-dd HH:mm:ss} {1}" -f (Get-Date), $Message)
}

if (Test-Path $Paused) { exit 0 }
if (-not $EnvFile -or -not (Test-Path $EnvFile)) {
    Write-KeepaliveLog "missing env file '$EnvFile'"
    exit 2
}
if (-not (Test-Path $Bash)) {
    Write-KeepaliveLog "missing Git Bash at '$Bash' (set QF_BASH)"
    exit 2
}

$running = Get-CimInstance Win32_Process -Filter "Name = 'java.exe'" |
    Where-Object { $_.CommandLine -like '*com.quantlink.fin.runner.panel.OptionPanelMain*' }
if ($running) { exit 0 }

Write-KeepaliveLog "panel not running, starting it"
# Git Bash takes forward-slash Windows paths; the launcher sources the env file
# itself. Output goes to the panel log, the window stays open for Ctrl+C.
function ConvertTo-BashPath([string]$Path) { (Resolve-Path $Path).Path -replace '\\', '/' }
$command = "exec '{0}' '{1}' >> '{2}' 2>&1" -f (ConvertTo-BashPath $Launcher),
    (ConvertTo-BashPath $EnvFile), ($PanelLog -replace '\\', '/')
Start-Process -FilePath $Bash -ArgumentList @('-c', "`"$command`"") `
    -WorkingDirectory $Root -WindowStyle Minimized
