@echo off
setlocal
title InfoSET USB
cd /d "%~dp0"
rem The phone Web server must be running. If you changed its port, edit 8080 below.
set "PHONE_PORT=8080"
where.exe adb.exe >nul 2>&1
if errorlevel 1 (
  echo Place this file next to adb.exe in Android SDK platform-tools.
  pause
  exit /b 1
)
echo Connect one Android phone with a USB data cable and accept the USB debugging prompt on that phone.
echo This opens the InfoSET Web server on this computer. Keep this window open while using it.
adb.exe -d get-state >nul
if errorlevel 1 goto failed
adb.exe -d forward --no-rebind tcp:18080 tcp:%PHONE_PORT%
if errorlevel 1 goto failed
echo Opening http://127.0.0.1:18080/
start "" "http://127.0.0.1:18080/"
echo When finished, press any key here to remove forwarding.
pause >nul
adb.exe -d forward --remove tcp:18080
exit /b
:failed
echo Check USB debugging, your data cable and whether another copy is using port 18080.
pause
exit /b 1
