@echo off
setlocal
cd /d "%~dp0"
chcp 65001 >nul
if not exist "test-classes\station\StationTest.class" (
    call "%~dp0Build.cmd"
    if errorlevel 1 exit /b 1
)
java -Dfile.encoding=UTF-8 -Dsun.stdout.encoding=UTF-8 -Djava.awt.headless=true -cp "test-classes;classes;lib\*" station.StationTest
if errorlevel 1 goto :error
java -Dfile.encoding=UTF-8 -cp "test-classes;classes;lib\*" station.GuiTest
if errorlevel 1 goto :error
echo All tests passed.
if /i not "%~1"=="--quiet" pause
exit /b 0
:error
echo Tests failed.
if /i not "%~1"=="--quiet" pause
exit /b 1
