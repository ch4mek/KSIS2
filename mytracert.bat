@echo off
chcp 65001 >nul
REM Traceroute utility launcher script
REM Usage: mytracert [options] <destination>
REM 
REM Options:
REM   -n             Disable DNS resolution (show IP addresses only)
REM   -m <max>       Maximum number of hops (default: 30)
REM   -q <num>       Number of probes per hop (default: 3)
REM   -w <ms>        Wait timeout for each probe in ms (default: 3000)
REM   -h, --help     Display help message

REM Compile if needed
if not exist "%~dp0out" mkdir "%~dp0out"
javac -encoding UTF-8 -cp "%~dp0lib\jna-5.13.0.jar;%~dp0lib\jna-platform-5.13.0.jar" -d "%~dp0out" "%~dp0src\*.java" 2>nul

java -Dfile.encoding=UTF-8 -cp "%~dp0out;%~dp0lib\jna-5.13.0.jar;%~dp0lib\jna-platform-5.13.0.jar" TracerouteMain %*
