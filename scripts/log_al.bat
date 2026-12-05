@echo off
set ADB=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe
set OUT=%~dp0..\docs\logcat_son.txt
echo Asistan loglari aliniyor...
"%ADB%" -d logcat -d -v time Asistan:V AndroidRuntime:E ActivityTaskManager:I ActivityManager:W SpeechRecognizer:V VoskAPI:V *:S > "%OUT%" 2>&1
echo ==== HATALAR (son 300) ==== >> "%OUT%"
"%ADB%" -d logcat -d -v time *:E -t 300 >> "%OUT%" 2>&1
echo ==== KONUSMA GECMISI (son 300) ==== >> "%OUT%"
"%ADB%" -d shell "run-as com.yakamoz.app tail -n 300 files/gecmis.txt" >> "%OUT%" 2>&1
echo ==== UYGULAMA DOSYALARI ==== >> "%OUT%"
"%ADB%" -d shell run-as com.yakamoz.app ls -laR files >> "%OUT%" 2>&1
echo ==== SERVISLER ==== >> "%OUT%"
"%ADB%" -d shell dumpsys activity services com.yakamoz.app >> "%OUT%" 2>&1
echo Bitti: %OUT%
timeout /t 2 >nul
