@echo off
setlocal EnableExtensions DisableDelayedExpansion
cd /d "%~dp0" || exit /b 1
chcp 65001 >nul
call scripts\java-env.cmd test || goto failed
if not exist "test-classes\station\WebServerTest.class" (
    call Build.cmd || goto failed
)
set "CP=test-classes;classes;src;lib\*"
"%JAVA_EXE%" -Dfile.encoding=UTF-8 -Dsun.stdout.encoding=UTF-8 "-Duser.home=%PROFILE_DIR%" -Djava.awt.headless=true -cp "%CP%" station.StationTest
if errorlevel 1 goto failed
"%JAVA_EXE%" -Dfile.encoding=UTF-8 -Dsun.stdout.encoding=UTF-8 "-Duser.home=%PROFILE_DIR%" -Djava.awt.headless=true -cp "%CP%" station.WebServerTest
if errorlevel 1 goto failed
if /i "%~1"=="--headless" goto success
"%JAVA_EXE%" -Dfile.encoding=UTF-8 -Dsun.stdout.encoding=UTF-8 "-Duser.home=%PROFILE_DIR%" -cp "%CP%" station.GuiTest
if errorlevel 1 goto failed
:success
echo All requested regression tests passed.
if exist "%PROFILE_DIR%\." rmdir "%PROFILE_DIR%" 2>nul
if "%~1"=="" pause
exit /b 0
:failed
echo Test failed. See the first error above.
if "%~1"=="" pause
exit /b 1
