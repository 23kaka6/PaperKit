@echo off
setlocal
cd /d "%~dp0"
if not defined PORT set "PORT=15008"
if not defined PPOCR_BENCH_THREADS set "PPOCR_BENCH_THREADS=4"
if not defined JAVA_HOME if exist ".runtime\java-home.txt" set /p JAVA_HOME=<".runtime\java-home.txt"
set "JAVA_CMD=java"
if exist "%JAVA_HOME%\bin\java.exe" set "JAVA_CMD=%JAVA_HOME%\bin\java.exe"
if not exist "target\pdf-parser-1.0.0.jar" (
  echo Missing application JAR. Build it first with mvn verify.
  pause
  exit /b 1
)
echo PaperKit - http://127.0.0.1:%PORT%/
echo Press Ctrl+C to stop the server.
"%JAVA_CMD%" -Xmx768m -jar "target\pdf-parser-1.0.0.jar" --server.address=127.0.0.1 --server.port=%PORT%
if errorlevel 1 pause
