@echo off
python "%~dp0setup.py" %* --run
exit /b %errorlevel%
