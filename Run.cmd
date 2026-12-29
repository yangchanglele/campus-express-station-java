@echo off
setlocal EnableExtensions DisableDelayedExpansion
cd /d "%~dp0" || exit /b 1
chcp 65001 >nul
if /i "%~1"=="--cloud" (
    call Cloud.cmd
    exit /b
)
call scripts\java-env.cmd desktop || goto failed
if not exist "classes\station\Main.class" (
    call Build.cmd || goto failed
)
if /i "%~1"=="--check" (
    "%JAVA_EXE%" -Dfile.encoding=UTF-8 "-Duser.home=%PROFILE_DIR%" -Djava.awt.headless=true -cp "classes;src;lib\*" station.Main --check
    exit /b
)
echo 校园快递驿站  /  Swing 桌面端
echo 首次打开会在 data 文件夹中初始化本地 H2 数据库。
echo 登录页可点“管理员”填入演示账号。使用期间请保留此窗口。
"%JAVA_EXE%" -Dfile.encoding=UTF-8 "-Duser.home=%PROFILE_DIR%" -cp "classes;src;lib\*" station.Main
if errorlevel 1 goto failed
exit /b 0
:failed
echo 无法启动。请完整解压到可写目录，再运行 Check.cmd 查看错误。
if /i not "%~1"=="--check" pause
exit /b 1
