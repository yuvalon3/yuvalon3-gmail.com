@echo off
REM Windows: double-click to start
cd /d "%~dp0"
python -m pip install -q -U -r requirements.txt
python server.py --lan
pause
