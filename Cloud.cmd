@echo off
setlocal
cd /d "%~dp0"
if not exist "classes\station\Main.class" goto :error
if exist "runtime\bin\javaw.exe" (
    start "" "runtime\bin\javaw.exe" -Dfile.encoding=UTF-8 -cp "classes;lib\*" station.Main --cloud
    exit /b
)
java -Dfile.encoding=UTF-8 -cp "classes;lib\*" station.Main --cloud
if not errorlevel 1 exit /b
:error
echo Extract the whole folder. The desktop app requires Java 17 or newer.
pause
