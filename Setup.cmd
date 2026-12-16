@echo off
cd /d "%~dp0"
where pwsh.exe >nul 2>&1 || (echo Install PowerShell 7 first. & pause & exit /b 1)
pwsh.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0Setup.ps1"
pause
