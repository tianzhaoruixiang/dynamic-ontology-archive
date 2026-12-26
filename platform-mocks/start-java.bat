@echo off
setlocal
cd /d %~dp0
if not exist out mkdir out
javac -encoding UTF-8 -d out src\mock\PlatformMockServer.java
if errorlevel 1 exit /b 1
echo Starting platform-mocks on :11010 ...
java -cp out mock.PlatformMockServer 11010 data\users.json
