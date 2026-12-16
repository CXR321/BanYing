@echo off
pwsh.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0Shelf\start.ps1"
if errorlevel 1 pause
