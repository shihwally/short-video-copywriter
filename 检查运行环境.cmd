@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0"
set "PY=%~dp0runtime\python\python.exe"
if not exist "%PY%" set "PY=python"
"%PY%" -I -X utf8 -B tools\self_check.py --full
set "RET=%ERRORLEVEL%"
pause
exit /b %RET%
