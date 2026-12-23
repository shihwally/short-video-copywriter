@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0"
set "PYTHONUTF8=1"
set "PYTHONPATH="
set "PYTHONNOUSERSITE=1"
set "PY=%~dp0runtime\python\python.exe"
if not exist "%PY%" (
  echo 请先完整解压电脑后台包，再双击 安装离线版到手机。
  pause
  exit /b 1
)
"%PY%" -I -X utf8 -B -u tools\usb_phone.py --offline-install
set "RESULT=%ERRORLEVEL%"
pause
exit /b %RESULT%
