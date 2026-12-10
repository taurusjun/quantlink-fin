@echo off
rem Dumps the option expiry master the panel reads.
rem
rem Credentials come from ~/.quantlink/credentials.env, the project's usual
rem place for secrets; nothing is stored in this repository. The dump script
rem prefers the quantlink MCP server (QUANTLINK_MCP_URL / QUANTLINK_MCP_BASIC)
rem and falls back to a direct database connection (QF_INSTRUMENT_DB_*) if one
rem is set.
rem
rem Scheduled with:
rem   schtasks /create /tn "option_expiry_dump" /f ^
rem     /tr "\"%~f0\"" ^
rem     /sc WEEKLY /d MON,TUE,WED,THU,FRI /st 19:15
rem
rem It runs about ten minutes after the Wind sync writes
rem wind_option_description (weekdays around 19:03), so the file always
rem reflects the latest warehouse contents.

setlocal enabledelayedexpansion

set "SCRIPT=%~dp0dump_option_expiry.py"
set "OUT=%QF_PANEL_INSTRUMENT_MASTER%"
if "%OUT%"=="" set "OUT=%~dp0..\..\var\instrument_master.csv"

set "CRED=%USERPROFILE%\.quantlink\credentials.env"
if not exist "%CRED%" (
  echo [expiry-dump] missing %CRED% 1>&2
  exit /b 2
)

rem Load the credential file into this process only. Comment lines start with #.
for /f "usebackq tokens=1,* delims==" %%a in ("%CRED%") do (
  set "KEY=%%a"
  set "VAL=%%b"
  if not "!KEY!"=="" (
    if not "!KEY:~0,1!"=="#" set "!KEY!=!VAL!"
  )
)

python "%SCRIPT%" --out "%OUT%"
if errorlevel 1 (
  echo [expiry-dump] dump failed; the panel keeps the previous file 1>&2
  exit /b 1
)
exit /b 0
