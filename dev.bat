@echo off
setlocal
cd /d "%~dp0"
if not exist "%JAVA_HOME%\bin\javac.exe" (
    echo Set JAVA_HOME to a JDK 21 directory. 1>&2
    exit /b 1
)
if not defined VELOCORE_HOME set "VELOCORE_HOME=%CD%\.local"
for %%D in (g t h a l) do if not exist "%VELOCORE_HOME%\%%D" mkdir "%VELOCORE_HOME%\%%D" || exit /b 1
set "GRADLE_USER_HOME=%VELOCORE_HOME%\g"
set "TEMP=%VELOCORE_HOME%\t"
set "TMP=%TEMP%"
set "APPDATA=%VELOCORE_HOME%\a"
set "LOCALAPPDATA=%VELOCORE_HOME%\l"
set "JAVA_TOOL_OPTIONS=-Duser.home="%VELOCORE_HOME%\h" -Djava.io.tmpdir="%TEMP%" -XX:-UsePerfData"
call gradlew.bat --no-daemon --console=plain %*
exit /b %ERRORLEVEL%
