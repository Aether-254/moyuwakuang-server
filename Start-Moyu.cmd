@echo off
setlocal
title Moyu Minecraft Server
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0local\start-moyu.ps1"
set "MoyuExitCode=%ERRORLEVEL%"
echo.
if not "%MoyuExitCode%"=="0" echo Startup failed. See the message above and local\start-moyu.log.
echo Press any key to close this launcher window.
pause >nul
exit /b %MoyuExitCode%
