@echo off
setlocal EnableExtensions DisableDelayedExpansion
cd /d "%~dp0.." || exit /b 1
call RunWeb.cmd %*
exit /b %errorlevel%
