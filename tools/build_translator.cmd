@echo off
setlocal EnableExtensions
chcp 65001 >nul
cd /d "%~dp0.."
if not defined WENAN_LLAMA_SOURCE set "WENAN_LLAMA_SOURCE=%CD%\.qa\mobile2\llama.cpp-b4768955c47f8052710dbbe0cbf816f9e7aca93d"
if not defined WENAN_CMAKE set "WENAN_CMAKE=%CD%\.qa\mobile2\cmake\data\bin\cmake.exe"
if not defined WENAN_NINJA set "WENAN_NINJA=%CD%\.qa\mobile2\ninja-1.11.1.4.data\scripts\ninja.exe"
if not defined WENAN_MSVC set "WENAN_MSVC=%ProgramFiles(x86)%\Microsoft Visual Studio\2022\BuildTools\VC\Auxiliary\Build\vcvars64.bat"
set "BUILD=%CD%\.qa\mobile2\desktop-mt"
if not exist "%WENAN_MSVC%" exit /b 2
call "%WENAN_MSVC%"
if errorlevel 1 exit /b 1
"%WENAN_CMAKE%" -S tools\native_translator -B "%BUILD%" -G Ninja "-DCMAKE_MAKE_PROGRAM=%WENAN_NINJA%" -DCMAKE_TRY_COMPILE_CONFIGURATION=Release -DCMAKE_BUILD_TYPE=Release "-DLLAMA_SRC=%WENAN_LLAMA_SOURCE%"
if errorlevel 1 exit /b 1
"%WENAN_CMAKE%" --build "%BUILD%" --parallel 4 --target wenan-translate
if errorlevel 1 exit /b 1
if not exist "runtime\translate" mkdir "runtime\translate"
copy /y "%BUILD%\wenan-translate.exe" "runtime\translate\wenan-translate.exe" >nul
exit /b %errorlevel%
