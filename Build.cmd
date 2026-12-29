@echo off
setlocal EnableExtensions DisableDelayedExpansion
cd /d "%~dp0" || exit /b 1
call scripts\java-env.cmd build || exit /b 1
if not defined JAVAC_EXE (
    echo [ERROR] Rebuilding requires a full JDK 17+. The portable runtime is for running and testing only.
    exit /b 1
)
if not exist classes\station\assets mkdir classes\station\assets
if not exist test-classes mkdir test-classes
"%JAVAC_EXE%" --release 17 -encoding UTF-8 -cp "lib\*" -d classes src\station\*.java web-workbench\src\station\*.java
if errorlevel 1 exit /b 1
copy /y "src\station\assets\*" "classes\station\assets\" >nul || exit /b 1
"%JAVAC_EXE%" --release 17 -encoding UTF-8 -cp "classes;lib\*" -d test-classes test\station\*.java web-workbench\test\station\*.java
if errorlevel 1 exit /b 1
echo Build OK. Run.cmd for Swing, RunWeb.cmd for Web, Test.cmd for regression tests.
exit /b 0
