@echo off
cd /d "%~dp0"

echo ========================================
echo   Git 一键提交并推送到 GitHub
echo ========================================
echo.

git status -s
echo.

set "HAS_CHANGES="
for /f "delims=" %%i in ('git status --porcelain') do set "HAS_CHANGES=1"
if not defined HAS_CHANGES (
    echo 当前没有检测到文件改动，无需提交。
    echo.
    pause
    exit /b 0
)

set "msg="
set /p "msg=请输入本次提交说明（直接回车使用默认时间）: "
if "%msg%"=="" (
    for /f "delims=" %%t in ('powershell -NoProfile -Command "Get-Date -Format 'yyyy-MM-dd HH:mm'"') do set "msg=Update %%t"
)

echo.
echo [1/3] 正在添加文件...
git add .
if errorlevel 1 goto :fail

echo [2/3] 正在提交: %msg%
git commit -m "%msg%"
if errorlevel 1 goto :fail

echo [3/3] 正在推送到 GitHub...
git push
if errorlevel 1 (
    echo.
    echo 推送失败，尝试先同步远程更新...
    git pull --rebase
    if errorlevel 1 goto :fail
    git push
    if errorlevel 1 goto :fail
)

echo.
echo ========================================
echo   提交并推送成功！
echo ========================================
echo.
pause
exit /b 0

:fail
echo.
echo ========================================
echo   操作失败，请查看上方报错信息。
echo ========================================
echo.
pause
exit /b 1