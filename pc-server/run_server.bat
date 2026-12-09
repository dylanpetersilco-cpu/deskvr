@echo off
REM DeskVR PC companion launcher. Double-click this file.
cd /d "%~dp0"
where py >nul 2>nul
if %errorlevel%==0 (set PY=py -3) else (set PY=python)
if not exist ".venv\Scripts\python.exe" (
  echo Creating a private Python environment in .venv ...
  %PY% -m venv .venv
  if errorlevel 1 (
    echo Python was not found. Install it with:  winget install Python.Python.3.12
    pause
    exit /b 1
  )
)
echo Installing / checking requirements ...
".venv\Scripts\python.exe" -m pip install --disable-pip-version-check -q -r requirements.txt
if errorlevel 1 (
  echo Could not install requirements. Check your internet connection.
  pause
  exit /b 1
)
".venv\Scripts\python.exe" server.py %*
pause
