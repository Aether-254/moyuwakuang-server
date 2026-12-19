@echo off
setlocal
title Update Moyu Zones to 0.3.2
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0local\install-zones-0.3.2.ps1"
set "MoyuExitCode=%ERRORLEVEL%"
echo.
echo Press any key to close this window.
pause >nul
exit /b %MoyuExitCode%
