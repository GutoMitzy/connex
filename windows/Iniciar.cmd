@echo off
setlocal
cd /d "%~dp0.."
if not exist ".venv\Scripts\python.exe" (echo Execute primeiro windows\Instalar.cmd. & pause & exit /b 1)
".venv\Scripts\python.exe" -m receiver.main %*
if errorlevel 1 pause
