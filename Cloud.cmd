@echo off
setlocal EnableExtensions DisableDelayedExpansion
cd /d "%~dp0" || exit /b 1
call scripts\java-env.cmd configured || exit /b 1
if not exist "classes\station\Main.class" (
    call Build.cmd || exit /b 1
)
echo Cloud mode uses MySQL. An empty schema is initialized with example data.
"%JAVA_EXE%" -Dfile.encoding=UTF-8 -cp "classes;src;lib\*" station.Main --cloud %*
exit /b %errorlevel%
