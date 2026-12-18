@echo off
setlocal
cd /d "%~dp0"
chcp 65001 >nul
set "JAVA=java"
if exist "runtime\bin\java.exe" set "JAVA=runtime\bin\java.exe"
"%JAVA%" -Dfile.encoding=UTF-8 -Dsun.stdout.encoding=UTF-8 -Djava.awt.headless=true -cp "test-classes;classes;lib\*" station.StationTest
if errorlevel 1 goto :error
"%JAVA%" -Dfile.encoding=UTF-8 -Dsun.stdout.encoding=UTF-8 -cp "test-classes;classes;lib\*" station.GuiTest
if errorlevel 1 goto :error
echo Tests OK.
if /i not "%~1"=="--quiet" pause
exit /b 0
:error
echo Tests failed.
if /i not "%~1"=="--quiet" pause
exit /b 1
