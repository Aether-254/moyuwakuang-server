@echo off
rem Windows launcher. "start.bat setup" asks the setup questions again.
setlocal
chcp 65001 >nul
cd /d "%~dp0"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File setup\java.ps1
if errorlevel 1 goto end
set /p MOYU_JAVA_EXE=<runtime\java-path.txt
"%MOYU_JAVA_EXE%" -Xmx128m -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 setup\Launcher.java %*
:end
if not defined MOYU_NO_PAUSE pause
