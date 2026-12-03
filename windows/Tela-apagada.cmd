@echo off
setlocal
set "SCRCPY="
if exist "%~dp0scrcpy.exe" set "SCRCPY=%~dp0scrcpy.exe"
if not defined SCRCPY for %%I in (scrcpy.exe) do set "SCRCPY=%%~$PATH:I"
if not defined SCRCPY (
    echo ConneX precisa do scrcpy para apagar o painel do Android.
    echo Instale com: winget install --exact --id Genymobile.scrcpy
    echo Depois abra um novo terminal ou coloque este arquivo ao lado de scrcpy.exe.
    pause
    exit /b 1
)
echo Abra o ConneX no celular desbloqueado e conecte ao receptor.
echo Use um unico Android autorizado por USB ou depuracao sem fio.
echo Deixe a janela aberta enquanto joga. Para reacender o painel, use o botao de energia.
"%SCRCPY%" --turn-screen-off --no-power-on --no-audio --no-clipboard-autosync --max-fps=1 --max-size=320 --window-title=ConneX
set "RESULT=%ERRORLEVEL%"
if not "%RESULT%"=="0" (
    echo Verifique a mensagem acima e confira o aparelho com adb devices.
    pause
)
exit /b %RESULT%
