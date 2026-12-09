@echo off
REM Builds DeskVR-PC.exe (one file, with window and tray icon) into ..\dist\.
REM Needs Python 3.12 from python.org or:  winget install Python.Python.3.12
cd /d "%~dp0"
where py >nul 2>nul
if %errorlevel%==0 (set PY=py -3.12) else (set PY=python)
if not exist ".venv-build\Scripts\python.exe" %PY% -m venv .venv-build || goto :fail
".venv-build\Scripts\python.exe" -m pip install --disable-pip-version-check -q -r requirements.txt pyinstaller==6.22.3 || goto :fail
REM Pinned Virtual Display Driver zip (MIT), SHA-256 checked, bundled so the app never downloads it.
".venv-build\Scripts\python.exe" vdd.py --fetch vdd || goto :fail
".venv-build\Scripts\python.exe" -m PyInstaller --noconfirm --clean --distpath ..\dist --workpath build DeskVR-PC.spec || goto :fail
echo.
echo Built ..\dist\DeskVR-PC.exe
pause
exit /b 0
:fail
echo Build failed. Scroll up for the error.
pause
exit /b 1
