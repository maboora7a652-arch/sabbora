@echo off
rem Started by Updates.kt. Waits for the program to end, since Windows does not replace files that are in use.
rem Whole paths, because other programs bring a "find" of their own.
set "SYS=%SystemRoot%\System32"
for /l %%i in (1,1,60) do (
  "%SYS%\tasklist.exe" /fi "PID eq %SABBORA_PID%" /nh | "%SYS%\find.exe" "%SABBORA_PID%" >nul || goto install
  "%SYS%\ping.exe" -n 2 127.0.0.1 >nul
)
:install
"%SYS%\msiexec.exe" /i "%SABBORA_MSI%" /passive /norestart
echo installer %errorlevel%
start "" "%SABBORA_EXE%"
