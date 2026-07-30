@echo off
setlocal

set "ROOT=%~dp0"
set "APP_JAR=%ROOT%build\kafuscator.jar"

if not exist "%APP_JAR%" (
  powershell -NoProfile -ExecutionPolicy Bypass -File "%ROOT%build.ps1"
  if errorlevel 1 exit /b %errorlevel%
)

if defined JAVA_HOME (
  if exist "%JAVA_HOME%\bin\javaw.exe" (
    start "" "%JAVA_HOME%\bin\javaw.exe" -jar "%APP_JAR%" --gui %*
    exit /b 0
  )
  if exist "%JAVA_HOME%\bin\java.exe" (
    start "" "%JAVA_HOME%\bin\java.exe" -jar "%APP_JAR%" --gui %*
    exit /b 0
  )
)

where javaw.exe >nul 2>nul
if not errorlevel 1 (
  start "" javaw.exe -jar "%APP_JAR%" --gui %*
  exit /b 0
)

where java.exe >nul 2>nul
if not errorlevel 1 (
  start "" java.exe -jar "%APP_JAR%" --gui %*
  exit /b 0
)

echo Java was not found. Install a JDK or set JAVA_HOME.
pause
exit /b 1
