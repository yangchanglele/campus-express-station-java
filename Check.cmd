@echo off
setlocal EnableExtensions DisableDelayedExpansion
cd /d "%~dp0" || exit /b 1
chcp 65001 >nul
echo 校园快递驿站  /  检查 Java 和本地数据库
call Run.cmd --check
set "result=%errorlevel%"
if "%result%"=="0" echo 自检完成。首次运行后再次自检，不会重置已有台账。
if not "%result%"=="0" echo 自检失败。请关闭本目录下已打开的驿站窗口，并确认已解压到可写目录。
if /i not "%~1"=="--quiet" pause
exit /b %result%
