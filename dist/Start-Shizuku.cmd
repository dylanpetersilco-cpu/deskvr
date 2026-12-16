@echo off
rem Starts Shizuku on the phone over the USB cable, for DeskVR's DeX mode.
rem Shizuku stops every time the phone restarts: run this again after each restart.
rem Needs: adb (Android platform-tools) and USB debugging allowed on the phone.
setlocal
where adb >nul 2>nul || (echo adb was not found. Install Android platform-tools: winget install Google.PlatformTools & pause & exit /b 1)
adb devices | findstr /c:"unauthorized" >nul && (echo The phone is asking "Allow USB debugging?". Tick "Always allow" and tap Allow, then run this again. & pause & exit /b 1)
adb get-state >nul 2>nul || (echo No phone found. Plug it in with the USB cable and unlock it. If the phone shows nothing, turn off "Block commands by USB cable" in Samsung Auto Blocker. & pause & exit /b 1)
adb shell pm path moe.shizuku.privileged.api 2>nul | findstr /c:"package:" >nul || (echo Shizuku is not installed on the phone. Install it from Google Play first. & pause & exit /b 1)
echo Starting Shizuku...
adb shell "p=$(pm path moe.shizuku.privileged.api); p=${p#package:}; ${p%%base.apk}lib/arm64/libshizuku.so"
adb shell "pidof shizuku_server" >nul 2>nul && (echo. & echo Shizuku is running. DeX mode in DeskVR can open Android apps now.) || (echo. & echo Shizuku did not start. Open the Shizuku app on the phone to see why.)
pause
