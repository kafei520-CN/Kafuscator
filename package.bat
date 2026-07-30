@echo off
setlocal

set "ROOT=%~dp0"
powershell -NoProfile -ExecutionPolicy Bypass -File "%ROOT%package.ps1"
if errorlevel 1 (
  pause
  exit /b %errorlevel%
)

pause
