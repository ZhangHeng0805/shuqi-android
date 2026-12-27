@echo off
setlocal
cd /d "%~dp0"
where pwsh >nul 2>nul && (set "PS=pwsh") || (set "PS=powershell")
%PS% -NoProfile -ExecutionPolicy Bypass -File "%~dp0build-release.ps1" %*
echo.
echo 脚本已结束，按任意键关闭窗口。
pause >nul