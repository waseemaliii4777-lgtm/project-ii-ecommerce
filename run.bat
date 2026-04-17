@echo off
setlocal

set "PROJECT_DIR=%~dp0"
pushd "%PROJECT_DIR%"

call scripts\compile.bat
if errorlevel 1 (
    popd
    exit /b 1
)

set "JDK_BIN=C:\Program Files\Java\jdk-21.0.10\bin"
set "H2_JAR=%USERPROFILE%\.m2\repository\com\h2database\h2\2.2.224\h2-2.2.224.jar"
set "JACKSON_DATABIND=%USERPROFILE%\.m2\repository\com\fasterxml\jackson\core\jackson-databind\2.15.4\jackson-databind-2.15.4.jar"
set "JACKSON_CORE=%USERPROFILE%\.m2\repository\com\fasterxml\jackson\core\jackson-core\2.15.4\jackson-core-2.15.4.jar"
set "JACKSON_ANNOTATIONS=%USERPROFILE%\.m2\repository\com\fasterxml\jackson\core\jackson-annotations\2.15.4\jackson-annotations-2.15.4.jar"
set "CP=build\classes;%H2_JAR%;%JACKSON_DATABIND%;%JACKSON_CORE%;%JACKSON_ANNOTATIONS%"

echo.
echo Starting LMS application on http://localhost:8080
start "" http://localhost:8080
"%JDK_BIN%\java.exe" -cp "%CP%" com.waseemali.lms.Main

popd
endlocal
