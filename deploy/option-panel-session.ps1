# Runs the option panel during the trading sessions only, on a Windows host (pc117).
#
# Windows counterpart of deploy/option-panel-session.sh, same windows and same
# reconcile rule. A scheduled task runs it every two minutes:
#
#   inside a session window   start the panel if it is not running
#   outside every window      stop it gracefully if it is running
#
# Session windows (Asia/Shanghai, Mon=1), overridable by environment:
#   day    QF_PANEL_DAY_START  - QF_PANEL_DAY_STOP     Mon-Fri   default 08:45-15:10
#   night  QF_PANEL_NIGHT_START - 24:00                Mon-Fri   default 20:45
#          00:00 - QF_PANEL_NIGHT_STOP                 Tue-Sat   default 02:40
#
# Stopping: a script cannot send Ctrl+C to another console, and ending the
# process skips the shutdown hook that saves the quote centre. The panel is
# therefore started with QF_PANEL_STOP_FILE=<root>\var\panel.stop and exits
# normally when that file appears. Only a panel still alive after -StopWait
# seconds is ended by force, and that is logged.
#
# While <root>\var\panel-keepalive.paused exists this script does nothing
# (upgrades, debugging outside the session hours).
#
# Usage:
#   option-panel-session.ps1 -EnvFile D:\quantlink-fin\panel.env
#   option-panel-session.ps1 -InSession -Now '3 1000'     # answers yes/no
param(
    [string]$EnvFile = $env:QF_PANEL_ENV,
    [string]$Bash = $(if ($env:QF_BASH) { $env:QF_BASH } else { 'C:\Program Files\Git\bin\bash.exe' }),
    [string]$Launcher = $env:QF_PANEL_LAUNCHER,
    [string]$Now = $env:QF_PANEL_NOW,
    [int]$StopWait = 30,
    [switch]$InSession
)
$ErrorActionPreference = 'Stop'

$Root = Split-Path -Parent $PSScriptRoot
if (-not $Launcher) { $Launcher = Join-Path $Root 'deploy\run-option-panel.sh' }
$Var = Join-Path $Root 'var'
$Paused = if ($env:QF_PANEL_PAUSED) { $env:QF_PANEL_PAUSED } else { Join-Path $Var 'panel-keepalive.paused' }
$StopFile = if ($env:QF_PANEL_STOP_FILE) { $env:QF_PANEL_STOP_FILE } else { Join-Path $Var 'panel.stop' }
$LogDir = Join-Path $env:LOCALAPPDATA 'quantlink-fin'
$SessionLog = Join-Path $LogDir 'option-panel-session.log'
$PanelLog = Join-Path $LogDir 'option-panel.log'

function Get-Hhmm([string]$Name, [int]$Default) {
    $value = [Environment]::GetEnvironmentVariable($Name)
    if ($value) { [int]$value } else { $Default }
}
$DayStart = Get-Hhmm 'QF_PANEL_DAY_START' 845
$DayStop = Get-Hhmm 'QF_PANEL_DAY_STOP' 1510
$NightStart = Get-Hhmm 'QF_PANEL_NIGHT_START' 2045
$NightStop = Get-Hhmm 'QF_PANEL_NIGHT_STOP' 240

function Test-InSession([int]$Dow, [int]$Hhmm) {
    if ($Dow -le 5 -and $Hhmm -ge $DayStart -and $Hhmm -lt $DayStop) { return $true }
    if ($Dow -le 5 -and $Hhmm -ge $NightStart) { return $true }
    if ($Dow -ge 2 -and $Dow -le 6 -and $Hhmm -lt $NightStop) { return $true }
    return $false
}

if ($Now) {
    $parts = $Now.Split(' ', [StringSplitOptions]::RemoveEmptyEntries)
    $dow = [int]$parts[0]; $hhmm = [int]$parts[1]
} else {
    $shanghai = [TimeZoneInfo]::ConvertTimeBySystemTimeZoneId([DateTime]::UtcNow, 'China Standard Time')
    $dow = [int]$shanghai.DayOfWeek; if ($dow -eq 0) { $dow = 7 }
    $hhmm = $shanghai.Hour * 100 + $shanghai.Minute
}

if ($InSession) {
    if (Test-InSession $dow $hhmm) { 'yes' } else { 'no' }
    exit 0
}

New-Item -ItemType Directory -Force $LogDir | Out-Null
function Write-SessionLog([string]$Message) {
    Add-Content -Path $SessionLog -Value ("[panel-session] {0:yyyy-MM-dd HH:mm:ss} {1}" -f (Get-Date), $Message)
}

if (Test-Path $Paused) { exit 0 }

$panel = Get-CimInstance Win32_Process -Filter "Name = 'java.exe'" |
    Where-Object { $_.CommandLine -like '*com.quantlink.fin.runner.panel.OptionPanelMain*' } |
    Select-Object -First 1

if (Test-InSession $dow $hhmm) {
    if ($panel) { exit 0 }
    if (-not $EnvFile -or -not (Test-Path $EnvFile)) {
        Write-SessionLog "missing env file '$EnvFile'"
        exit 2
    }
    if (-not (Test-Path $Bash)) {
        Write-SessionLog "missing Git Bash at '$Bash' (set QF_BASH)"
        exit 2
    }
    Write-SessionLog "session open, panel not running: starting it"
    New-Item -ItemType Directory -Force (Split-Path -Parent $StopFile) | Out-Null
    # the panel inherits this and removes a stale stop file on start
    $env:QF_PANEL_STOP_FILE = $StopFile
    function ConvertTo-BashPath([string]$Path) { (Resolve-Path $Path).Path -replace '\\', '/' }
    $command = "exec '{0}' '{1}' >> '{2}' 2>&1" -f (ConvertTo-BashPath $Launcher),
        (ConvertTo-BashPath $EnvFile), ($PanelLog -replace '\\', '/')
    Start-Process -FilePath $Bash -ArgumentList @('-c', "`"$command`"") `
        -WorkingDirectory $Root -WindowStyle Minimized
    exit 0
}

if (-not $panel) { exit 0 }
Write-SessionLog "session closed: stopping panel pid $($panel.ProcessId)"
New-Item -ItemType File -Force $StopFile | Out-Null
for ($i = 0; $i -lt $StopWait; $i++) {
    if (-not (Get-Process -Id $panel.ProcessId -ErrorAction SilentlyContinue)) {
        Write-SessionLog "panel stopped, centres saved"
        exit 0
    }
    Start-Sleep -Seconds 1
}
Write-SessionLog "panel pid $($panel.ProcessId) still alive after ${StopWait}s, ending it (centre since the last 5-minute save is lost)"
Stop-Process -Id $panel.ProcessId -Force
Remove-Item -Force -ErrorAction SilentlyContinue $StopFile
exit 1
