@echo off
REM Builds the BotBrain jar on your own PC. Needs Java 25 and Gradle 9.6 installed (or use the GitHub method in HOW_TO_MAKE_THE_JAR.md).
cd /d "%~dp0"
where java >nul 2>nul
if errorlevel 1 (
  echo Java was not found. Install Java 25 first.
  pause
  exit /b 1
)
where gradle >nul 2>nul
if errorlevel 1 (
  echo Gradle was not found. Install Gradle 9.6 first, or use the GitHub method in HOW_TO_MAKE_THE_JAR.md.
  pause
  exit /b 1
)
echo Using:
java -version
call gradle build
if errorlevel 1 (
  echo.
  echo The build failed. Copy the red error text above and send it to me.
  pause
  exit /b 1
)
if not exist jar-output mkdir jar-output
copy /y build\libs\*.jar jar-output\ >nul
echo.
echo Done! Your jar is in the jar-output folder:
dir /b jar-output
pause
