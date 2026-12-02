@echo off
setlocal
cd /d "%~dp0.."
where py >nul 2>&1 || (echo Instale Python 3.11 x64 com o Python Launcher. & pause & exit /b 1)
py -3.11 -m venv .venv || goto :failed
set VGAMEPAD_SKIP_VIGEMBUS_INSTALL=true
".venv\Scripts\python.exe" -m pip install -r windows\requirements.txt || goto :failed
echo Instalacao concluida. Abra windows\Iniciar.cmd.
pause
exit /b 0
:failed
echo A instalacao falhou. Consulte a mensagem acima.
pause
exit /b 1
