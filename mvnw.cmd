@echo off
setlocal
cd /d "%~dp0"
if exist "%~dp0..\app\maven\bin\mvn.cmd" goto bundled
call mvn.cmd %*
exit /b %errorlevel%
:bundled
call "%~dp0..\app\maven\bin\mvn.cmd" %*
exit /b %errorlevel%
