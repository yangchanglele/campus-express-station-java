@echo off
setlocal
cd /d "%~dp0"
where javac >nul 2>&1 || (
    echo JDK 17 or newer is required. Please install JDK 17+ and ensure javac is on PATH.
    pause
    exit /b 1
)
if not exist "classes" mkdir "classes"
if not exist "test-classes" mkdir "test-classes"
javac --release 17 -encoding UTF-8 -cp "lib\*" -d classes src\station\*.java
if errorlevel 1 goto :error
if exist "src\station\assets" (
    if not exist "classes\station\assets" mkdir "classes\station\assets"
    xcopy /y /q "src\station\assets\*.*" "classes\station\assets\" >nul
)
javac --release 17 -encoding UTF-8 -cp "classes;lib\*" -d test-classes test\station\*.java
if errorlevel 1 goto :error
echo Build OK. Run Run.cmd or Test.cmd.
exit /b 0
:error
echo Compilation failed.
pause
exit /b 1
