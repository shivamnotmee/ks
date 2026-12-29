@echo off
title KS Vivo 1820 Optimizer (No Root, 100%% Reversible)
echo ============================================================
echo   KS Optimizer for Vivo 1820 (Funtouch OS 4.5 / Android 8.1)
echo ============================================================
echo 1. Connect your Vivo 1820 via USB with USB Debugging ON.
echo 2. Accept the RSA USB debugging prompt on your phone screen.
echo.
adb devices
echo.
echo [1/3] Trimming ALL Android app caches system-wide...
adb shell pm trim-caches 999G
echo.
echo [2/3] Disabling Vivo bottom Control Center slider (com.vivo.upslide)...
adb shell pm disable-user --user 0 com.vivo.upslide
echo.
echo [3/3] Allowing KS in background / battery idle whitelist...
adb shell dumpsys deviceidle whitelist +com.shivamnotmee.ks
echo.
echo Done! To restore Vivo bottom slider anytime, run:
echo   adb shell pm enable com.vivo.upslide
pause
