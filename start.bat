@echo off
cd /d "%~dp0"
where java >nul 2>nul
if errorlevel 1 (
  echo Java was not found. Install Temurin 11 ^(JDK, .msi^) from https://adoptium.net/temurin/releases/?version=11
  echo Then open this file again.
  pause
  exit /b 1
)
echo Starting RuneLite with Atmospheric Depth. The first start downloads RuneLite and can take a few minutes.
call gradlew.bat run
if errorlevel 1 pause
