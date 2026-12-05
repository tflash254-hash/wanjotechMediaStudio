@echo off
REM Run this ON WINDOWS, once, to produce the installable .exe.
REM PyInstaller builds for the operating system it runs on, so this step cannot be
REM done for you on a Linux machine - it has to run here.

setlocal
cd /d "%~dp0"

echo Creating a private Python environment (venv)...
py -3 -m venv venv
call venv\Scripts\activate.bat

echo Installing requirements...
pip install --upgrade pip
pip install -r requirements.txt

echo Building WanjoTechVirtualCamera.exe ...
pyinstaller --noconfirm --windowed --onefile ^
  --name "WanjoTechVirtualCamera" ^
  --icon "app\icon_256.ico" ^
  --paths "app" ^
  "app\main.py"

echo.
echo Done. Your installable program is at: dist\WanjoTechVirtualCamera.exe
echo Give that one file to your workers/students - it needs no Python installed.
echo IMPORTANT: each computer also needs the OBS Virtual Camera driver installed once
echo (install OBS Studio from obsproject.com, then the virtual camera works even
echo without opening OBS again). See README.md.
pause
