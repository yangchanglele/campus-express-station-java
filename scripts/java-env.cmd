@echo off
rem Called inside the launcher's setlocal. Nothing changes the machine PATH.
set "JAVA_EXE="
set "JAVAC_EXE="
if exist "runtime\bin\java.exe" (
    set "JAVA_EXE=%CD%\runtime\bin\java.exe"
    if exist "runtime\bin\javac.exe" set "JAVAC_EXE=%CD%\runtime\bin\javac.exe"
)
if not defined JAVA_EXE if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA_EXE=%JAVA_HOME%\bin\java.exe"
if not defined JAVAC_EXE if defined JAVA_HOME if exist "%JAVA_HOME%\bin\javac.exe" set "JAVAC_EXE=%JAVA_HOME%\bin\javac.exe"
if not defined JAVA_EXE for %%J in (java.exe) do set "JAVA_EXE=%%~$PATH:J"
if not defined JAVAC_EXE for %%J in (javac.exe) do set "JAVAC_EXE=%%~$PATH:J"
if not defined JAVA_EXE (
    echo [ERROR] Java 17+ not found. Use the Windows release ZIP or set JAVA_HOME to a JDK.
    exit /b 1
)
for %%F in (lib\h2-2.3.232.jar lib\flatlaf-3.5.4.jar lib\mysql-connector-j-8.4.0.jar) do if not exist "%%F" (
    echo [ERROR] Missing %%F. Extract the complete ZIP to a writable folder.
    exit /b 1
)
if /i "%~1"=="configured" exit /b 0
rem The demo must not use a developer's payment, SMS, SMTP or MySQL settings.
for /f "tokens=1 delims==" %%V in ('set STATION_ 2^>nul') do set "%%V="
set "JAVA_TOOL_OPTIONS="
set "_JAVA_OPTIONS="
set "JDK_JAVA_OPTIONS="
set "JDK_JAVAC_OPTIONS="
set "PROFILE_DIR=%CD%\data\settings"
if /i "%~1"=="web" set "PROFILE_DIR=%CD%\web-workbench\data\settings"
if /i "%~1"=="test" set "PROFILE_DIR=%TEMP%\station-test-%RANDOM%-%RANDOM%"
if /i "%~1"=="build" exit /b 0
if not exist "%PROFILE_DIR%\." mkdir "%PROFILE_DIR%"
if not exist "%PROFILE_DIR%\." (
    echo [ERROR] Cannot create the settings folder. Extract to a writable folder.
    exit /b 1
)
exit /b 0
