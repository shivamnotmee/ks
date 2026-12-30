@echo off
title KS v1.2.0 1-Click Installer & Vivo 1820 Optimizer
echo ============================================================
echo   KS 1-Click Installer for Android 8.1+ (Vivo 1820 Ready)
echo ============================================================
echo.
set "APK_PATH=%~dp0..\app\build\outputs\apk\release\app-release.apk"
if not exist "%APK_PATH%" set "APK_PATH=%~dp0KS-v1.2.0.apk"

if not exist "%APK_PATH%" (
    echo Downloading latest KS-v1.2.0.apk from GitHub Releases...
    powershell -Command "Invoke-WebRequest -Uri 'https://github.com/shivamnotmee/ks/releases/latest/download/KS-v1.2.0.apk' -OutFile '%~dp0KS-v1.2.0.apk'"
    set "APK_PATH=%~dp0KS-v1.2.0.apk"
)

echo Checking connected phone via ADB...
adb devices
echo.
echo Installing KS (%APK_PATH%)...
adb install -r -g "%APK_PATH%"
echo.
echo Applying Vivo 1820 speed & top-slider optimizations...
adb shell pm trim-caches 999G
adb shell pm disable-user --user 0 com.vivo.upslide
adb shell dumpsys deviceidle whitelist +com.shivamnotmee.ks
adb shell am start -n com.shivamnotmee.ks/.setup.SetupWizardActivity
echo.
echo Done! KS v1.2.0 is installed and Setup Wizard is open on your phone.
pause
