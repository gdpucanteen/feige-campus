@echo off
:loop
if "%~1"=="" goto end
set "A=%~1"
echo.ARG=[%A%]
echo.%A%| findstr /b /r /c:"--host=" /c:"--port=" /c:"--user=" >nul
echo.DECISION_ERRORLEVEL=%errorlevel%
shift
goto loop
:end
