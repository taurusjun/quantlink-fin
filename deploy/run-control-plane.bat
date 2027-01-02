@echo off
rem Starts the control plane on a Windows host (server243) without systemd.
rem
rem The database password is read from the host credential file, so neither this
rem script nor the scheduled task carries a secret. Register with:
rem   schtasks /create /tn "quantlink_control_plane" /f /tr "\"%~f0\"" /sc ONLOGON /rl HIGHEST
rem
rem Set QF_HTTP_PORT to the environment's port (18081 dev, 18082 prod): the two
rem instances must use different databases, see docs/runbooks/control-plane-243.md.
setlocal enabledelayedexpansion
if not defined QF_DEPLOY_ENV set "QF_DEPLOY_ENV=shadow"

set "ROOT=%~dp0.."
set "CRED=%USERPROFILE%\.quantlink\control-plane.env"
if not exist "%CRED%" set "CRED=C:\quantlink\control-plane.env"
if not exist "%CRED%" (
  echo [control-plane] missing credential file 1>&2
  exit /b 2
)

rem Load KEY=VALUE lines into this process only.
for /f "usebackq tokens=1,* delims==" %%a in ("%CRED%") do (
  set "KEY=%%a"
  set "VAL=%%b"
  if not "!KEY!"=="" (
    if not "!KEY:~0,1!"=="#" set "!KEY!=!VAL!"
  )
)

set "JAR=%ROOT%\backend\control-plane\build\libs\control-plane-0.1.0-SNAPSHOT.jar"
if not exist "%JAR%" (
  echo [control-plane] missing %JAR% 1>&2
  exit /b 1
)
set "LOG=%LOCALAPPDATA%\quantlink-fin\control-plane.log"
if not exist "%LOCALAPPDATA%\quantlink-fin" mkdir "%LOCALAPPDATA%\quantlink-fin"

rem JAVA_HOME may come from the env file; otherwise rely on PATH.
set "JAVA=java"
if defined JAVA_HOME set "JAVA=%JAVA_HOME%\bin\java.exe"

echo [control-plane] %DATE% %TIME% starting on port %QF_HTTP_PORT% >> "%LOG%"
"%JAVA%" -jar "%JAR%" >> "%LOG%" 2>&1
