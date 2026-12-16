@echo off
pwsh.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0Shelf\stop.ps1"
if errorlevel 1 pause
