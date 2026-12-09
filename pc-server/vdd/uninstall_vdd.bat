@echo off
REM Removes the DeskVR virtual monitors (Virtual Display Driver). Asks for admin.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0uninstall_vdd.ps1"
pause
