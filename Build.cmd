@echo off
setlocal
cd /d "%~dp0"
where javac >nul 2>&1 || (echo For rebuilding only, install JDK 17 or newer and put javac on PATH. & pause & exit /b 1)
javac --release 17 -encoding UTF-8 -cp "lib\*" -d classes src\station\*.java
if errorlevel 1 goto :error
javac --release 17 -encoding UTF-8 -cp "classes;lib\*" -d test-classes test\station\*.java
if errorlevel 1 goto :error
echo Build OK. Open Run.cmd or Test.cmd.
exit /b 0
:error
echo Compilation failed.
pause
exit /b 1
