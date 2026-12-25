@echo off
chcp 65001 >nul
set "JAVA_HOME=C:\Program Files\Android\Android Studio\jbr"
set LOG=%~dp0..\docs\release_build_son.txt
set GRADLE=
for /d %%d in ("%USERPROFILE%\.gradle\wrapper\dists\gradle-9.4.1-all\*") do if exist "%%d\gradle-9.4.1\bin\gradle.bat" set "GRADLE=%%d\gradle-9.4.1\bin\gradle.bat"
if "%GRADLE%"=="" (echo Gradle bulunamadi > "%LOG%" & exit /b 1)
cd /d "%~dp0.."
echo Release APK derleniyor... (1-3 dk)
call "%GRADLE%" :app:assembleRelease --console=plain > "%LOG%" 2>&1
echo CIKIS KODU %ERRORLEVEL% >> "%LOG%"
if exist app\build\outputs\apk\release\app-release.apk copy /y app\build\outputs\apk\release\app-release.apk "%~dp0..\Yakamoz-0.10.0.apk" >> "%LOG%"
echo Bitti.
timeout /t 3 >nul
