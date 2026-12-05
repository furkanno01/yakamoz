@echo off
chcp 65001 >nul
set ADB=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe
set DIR=%~dp0apk
set LOG=%~dp0..\docs\apk_yukle_son.txt
echo APK yukleme > "%LOG%"
for %%f in ("%DIR%\*.apk") do (
  echo Yukleniyor: %%~nxf
  echo == %%~nxf >> "%LOG%"
  "%ADB%" -d install -r "%%f" >> "%LOG%" 2>&1
)
echo Bitti.
timeout /t 3 >nul
