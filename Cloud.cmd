@echo off
setlocal
cd /d "%~dp0"
if not exist "classes\station\Main.class" (
    call "%~dp0Build.cmd"
    if errorlevel 1 exit /b 1
)
where javaw >nul 2>&1
if not errorlevel 1 (
    start "" javaw -Dfile.encoding=UTF-8 -cp "classes;lib\*" station.Main --cloud %*
    exit /b 0
)
java -Dfile.encoding=UTF-8 -cp "classes;lib\*" station.Main --cloud %*
if not errorlevel 1 exit /b 0
echo Failed to launch in cloud mode. Ensure JDK 17 or newer is installed and on PATH.
pause
exit /b 1
