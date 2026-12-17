@echo off
cd /d "%~dp0"
if exist gradlew.bat (
 call gradlew.bat --no-daemon :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease
) else (
 powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0bootstrap-gradle.ps1"
)
if errorlevel 1 exit /b 1
echo APKs en app\build\outputs\apk
