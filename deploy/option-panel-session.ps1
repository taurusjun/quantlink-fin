# Runs the centre service and the option panel during the trading sessions
# only, on a Windows host (pc117).
#
# Windows counterpart of deploy/option-panel-session.sh, same windows and same
# reconcile rule for each process. A scheduled task runs it every two minutes:
#
#   inside a session window   start it if it is not running
#   outside every window      stop it gracefully if it is running
#
# The centre service (deploy/run-centre-service.sh) computes the quote centre
# and publishes it, the panel (deploy/run-option-panel.sh) shows it; the centre
# service starts first and stops last. Without -Paper pc117 runs no media driver
# of its own: set QF_CENTRE_EMBEDDED_DRIVER=true and QF_CENTRE_AERON_DIR in the
# env file. With -Paper the standalone driver is used: QF_CENTRE_EMBEDDED_DRIVER=false.
#
# Session windows (Asia/Shanghai, Mon=1), overridable by environment:
#   day    QF_PANEL_DAY_START  - QF_PANEL_DAY_STOP     Mon-Fri   default 08:45-15:10
#   night  QF_PANEL_NIGHT_START - 24:00                Mon-Fri   default 20:45
#          00:00 - QF_PANEL_NIGHT_STOP                 Tue-Sat   default 02:40
#
# Stopping: a script cannot send Ctrl+C to another console, and ending the
# process skips the shutdown hook that saves the quote centre. Each process is
# therefore started with its own QF_STOP_FILE (<root>\var\centre.stop,
# <root>\var\panel.stop) and exits normally when that file appears. Only a
# process still alive after -StopWait seconds is ended by force, and that is logged.
#
# While <root>\var\panel-keepalive.paused exists this script does nothing
# (upgrades, debugging outside the session hours).
#
# -Paper adds paper trading of the vol_reversion strategy on pc117
# (docs/runbooks/volrev-paper-pc117.md): SimVenue on real quotes
# (deploy/run-sim-venue-paper.sh) and the strategy (deploy/run-volrev-paper.sh),
# started after the panel and stopped before it, the strategy first. They and the
# centre service need the standalone media driver (deploy/run-aeron-driver.sh),
# which runs all the time; this script only checks it is there.
#
# Usage:
#   option-panel-session.ps1 -EnvFile D:\quantlink-fin\panel.env
#   option-panel-session.ps1 -EnvFile D:\quantlink-fin\panel.env -Paper
#   option-panel-session.ps1 -InSession -Now '3 1000'     # answers yes/no
param(
    [string]$EnvFile = $env:QF_PANEL_ENV,
    [string]$Bash = $(if ($env:QF_BASH) { $env:QF_BASH } else { 'C:\Program Files\Git\bin\bash.exe' }),
    [string]$Launcher = $env:QF_PANEL_LAUNCHER,
    [string]$CentreLauncher = $env:QF_CENTRE_LAUNCHER,
    [string]$Now = $env:QF_PANEL_NOW,
    [int]$StopWait = 30,
    [switch]$Paper,
    [switch]$InSession
)

$env:QF_DEPLOY_ENV = if ($env:QF_DEPLOY_ENV) { $env:QF_DEPLOY_ENV } else { 'shadow' }
$ErrorActionPreference = 'Stop'

$Root = Split-Path -Parent $PSScriptRoot
if (-not $Launcher) { $Launcher = Join-Path $Root 'deploy\run-option-panel.sh' }
if (-not $CentreLauncher) { $CentreLauncher = Join-Path $Root 'deploy\run-centre-service.sh' }
$Var = Join-Path $Root 'var'
$Paused = if ($env:QF_PANEL_PAUSED) { $env:QF_PANEL_PAUSED } else { Join-Path $Var 'panel-keepalive.paused' }
$LogDir = Join-Path $env:LOCALAPPDATA 'quantlink-fin'
$SessionLog = Join-Path $LogDir 'option-panel-session.log'
$Processes = @(
    @{ Name = 'centre service'; Main = 'com.quantlink.fin.runner.centre.CentreServiceMain'; Launcher = $CentreLauncher
       Log = Join-Path $LogDir 'centre-service.log'; StopFile = Join-Path $Var 'centre.stop'
       Saved = ', centres saved'; Lost = ' (centre since the last 5-minute save is lost)' },
    @{ Name = 'panel'; Main = 'com.quantlink.fin.runner.panel.OptionPanelMain'; Launcher = $Launcher
       Log = Join-Path $LogDir 'option-panel.log'; StopFile = Join-Path $Var 'panel.stop'
       Saved = ''; Lost = '' }
)
if ($CentreLauncher -eq 'none') { $Processes = @($Processes[1]) }
if ($Paper) {
    $Processes += @(
        @{ Name = 'sim-venue'; Main = 'com.quantlink.fin.venue.SimVenueMain'
           Launcher = Join-Path $Root 'deploy\run-sim-venue-paper.sh'
           Log = Join-Path $LogDir 'sim-venue-paper.log'; StopFile = Join-Path $Var 'sim-venue.stop'
           Saved = ', positions saved'; Lost = ' (it saves after every fill: nothing is lost)' },
        @{ Name = 'vol_reversion'; Main = 'com.quantlink.fin.runner.RuntimeRunnerMain'
           Launcher = Join-Path $Root 'deploy\run-volrev-paper.sh'
           Log = Join-Path $LogDir 'volrev-paper.log'; StopFile = Join-Path $Var 'volrev.stop'
           Saved = ', state saved'; Lost = ' (state since its last 2-second save is lost)' }
    )
}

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

function Get-Running([string]$Main) {
    Get-CimInstance Win32_Process -Filter "Name = 'java.exe'" |
        Where-Object { $_.CommandLine -like "*$Main*" } |
        Select-Object -First 1
}

if (Test-InSession $dow $hhmm) {
    if (-not $EnvFile -or -not (Test-Path $EnvFile)) {
        Write-SessionLog "missing env file '$EnvFile'"
        exit 2
    }
    if (-not (Test-Path $Bash)) {
        Write-SessionLog "missing Git Bash at '$Bash' (set QF_BASH)"
        exit 2
    }
    function ConvertTo-BashPath([string]$Path) { (Resolve-Path $Path).Path -replace '\\', '/' }
    if ($Paper -and -not (Get-Running 'com.quantlink.fin.aeron.AeronMediaDriverMain')) {
        Write-SessionLog "media driver not running (deploy/run-aeron-driver.sh): the centre service, SimVenue and the strategy cannot start"
    }
    foreach ($p in $Processes) {
        if (Get-Running $p.Main) { continue }
        Write-SessionLog "session open, $($p.Name) not running: starting it"
        New-Item -ItemType Directory -Force (Split-Path -Parent $p.StopFile) | Out-Null
        # the process inherits this and removes a stale stop file on start
        $env:QF_STOP_FILE = $p.StopFile
        $command = "exec '{0}' '{1}' >> '{2}' 2>&1" -f (ConvertTo-BashPath $p.Launcher),
            (ConvertTo-BashPath $EnvFile), ($p.Log -replace '\\', '/')
        Start-Process -FilePath $Bash -ArgumentList @('-c', "`"$command`"") `
            -WorkingDirectory $Root -WindowStyle Minimized
        # the panel reads through the centre service's media driver: give it a moment to come up
        if ($p.Main -like '*CentreServiceMain') { Start-Sleep -Seconds 5 }
    }
    exit 0
}

$status = 0
# the panel first, the centre service last
[array]::Reverse($Processes)
foreach ($p in $Processes) {
    $proc = Get-Running $p.Main
    if (-not $proc) { continue }
    Write-SessionLog "session closed: stopping $($p.Name) pid $($proc.ProcessId)"
    New-Item -ItemType File -Force $p.StopFile | Out-Null
    $stopped = $false
    for ($i = 0; $i -lt $StopWait; $i++) {
        if (-not (Get-Process -Id $proc.ProcessId -ErrorAction SilentlyContinue)) { $stopped = $true; break }
        Start-Sleep -Seconds 1
    }
    if ($stopped) {
        Write-SessionLog "$($p.Name) stopped$($p.Saved)"
        continue
    }
    Write-SessionLog "$($p.Name) pid $($proc.ProcessId) still alive after ${StopWait}s, ending it$($p.Lost)"
    Stop-Process -Id $proc.ProcessId -Force
    Remove-Item -Force -ErrorAction SilentlyContinue $p.StopFile
    $status = 1
}
exit $status
