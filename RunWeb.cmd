@echo off
setlocal EnableExtensions DisableDelayedExpansion
cd /d "%~dp0" || exit /b 1
chcp 65001 >nul
call scripts\java-env.cmd web || goto failed
if not exist "classes\station\WebServer.class" (
    call Build.cmd || goto failed
)
set "STATION_HTTP_HOST=127.0.0.1"
set "STATION_HTTP_PORT=18960"
set "STATION_WEB_ROOT=web-workbench\web"
set "STATION_DATA_DIR=web-workbench\data"
echo 校园快递驿站  /  本地 Web 版
echo 出现 started 后打开 http://127.0.0.1:18960/ ，按 Ctrl+C 停止。
"%JAVA_EXE%" -Dfile.encoding=UTF-8 "-Duser.home=%PROFILE_DIR%" -cp "classes;src;lib\*" station.WebServer
if errorlevel 1 goto failed
exit /b 0
:failed
echo 无法启动本地 Web 服务。请检查文件是否完整、18960 端口是否已占用。
if /i not "%~1"=="--quiet" pause
exit /b 1
