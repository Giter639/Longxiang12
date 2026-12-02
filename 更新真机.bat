@echo off
setlocal
title FocusDu Phone Update
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0FocusDu\tools\install_to_phone.ps1"
set "EXIT_CODE=%ERRORLEVEL%"
if not "%EXIT_CODE%"=="0" pause
exit /b %EXIT_CODE%