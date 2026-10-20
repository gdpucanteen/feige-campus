@echo off
rem V2 restore-drill mysql shim -> docker exec -i feige-v2-drill-mysql
setlocal
set "DARGS=exec -i"
if defined MYSQL_PWD set "DARGS=%DARGS% -e MYSQL_PWD=%MYSQL_PWD%"
set "DARGS=%DARGS% feige-v2-drill-mysql mysql --default-character-set=utf8mb4"
:loop
if "%~1"=="" goto run
set "A=%~1"
if /i "%A:~0,7%"=="--host=" goto skip1
if /i "%A:~0,7%"=="--port=" goto skip1
if /i "%A:~0,6%"=="--user=" goto skip1
if /i "%A%"=="--host" goto skip2
if /i "%A%"=="--port" goto skip2
if /i "%A%"=="--user" goto skip2
set "DARGS=%DARGS% "%A%""
:skip1
shift
goto loop
:skip2
shift
if "%~1"=="" goto run
shift
goto loop
:run
docker %DARGS%
exit /b %errorlevel%
