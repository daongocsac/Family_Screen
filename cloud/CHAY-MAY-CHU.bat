@echo off
chcp 65001 >nul
title Family Screen - May chu chuyen tin
cd /d "%~dp0"

echo ==================================================
echo   FAMILY SCREEN - CHAY THU TREN WINDOWS
echo ==================================================
echo.

where node >nul 2>nul
if errorlevel 1 (
  echo [!] May tinh cua ban chua cai Node.js.
  echo     Hay mo trinh duyet vao: https://nodejs.org
  echo     Tai ban "LTS" va bam Next lien tuc de cai dat.
  echo     Cai xong thi bam dup lai file CHAY-MAY-CHU.bat nay nhe!
  echo.
  pause
  exit /b 1
)

if not exist "node_modules" (
  echo [*] Lan dau chay, dang tai cac thanh phan can thiet...
  echo     (Vui long cho khoang 15-30 giay)
  call npm install --omit=dev
  if errorlevel 1 (
    echo.
    echo [!] Khong tai duoc. Hay kiem tra mang Internet roi thu lai.
    pause
    exit /b 1
  )
)

echo.
echo [*] Dang mo Family Screen...
echo     LUU Y: Neu Windows hien bang hoi tuong lua (Firewall),
echo            hay tich "Private networks" roi bam "Allow access".
echo.
node server.js
echo.
pause
