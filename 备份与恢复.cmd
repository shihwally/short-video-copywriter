@echo off
setlocal
chcp 65001 >nul
cd /d "%~dp0"
set "PY=%~dp0runtime\python\python.exe"
if not exist "%PY%" set "PY=python"
"%PY%" -I -X utf8 -B backup_cli.py
pause
