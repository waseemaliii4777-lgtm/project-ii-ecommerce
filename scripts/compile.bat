@echo off
setlocal

set "PROJECT_DIR=%~dp0.."
pushd "%PROJECT_DIR%"

if not exist "build\classes" mkdir "build\classes"

set "JDK_BIN=C:\Program Files\Java\jdk-21.0.10\bin"
set "H2_JAR=%USERPROFILE%\.m2\repository\com\h2database\h2\2.2.224\h2-2.2.224.jar"
set "JACKSON_DATABIND=%USERPROFILE%\.m2\repository\com\fasterxml\jackson\core\jackson-databind\2.15.4\jackson-databind-2.15.4.jar"
set "JACKSON_CORE=%USERPROFILE%\.m2\repository\com\fasterxml\jackson\core\jackson-core\2.15.4\jackson-core-2.15.4.jar"
set "JACKSON_ANNOTATIONS=%USERPROFILE%\.m2\repository\com\fasterxml\jackson\core\jackson-annotations\2.15.4\jackson-annotations-2.15.4.jar"
set "CP=%H2_JAR%;%JACKSON_DATABIND%;%JACKSON_CORE%;%JACKSON_ANNOTATIONS%"

echo Compiling project...
"%JDK_BIN%\javac.exe" -cp "%CP%" -d "build\classes" src\com\waseemali\lms\Main.java
if errorlevel 1 (
    echo.
    echo Compilation failed.
    popd
    exit /b 1
)

echo.
echo Compilation successful.
popd
endlocal
