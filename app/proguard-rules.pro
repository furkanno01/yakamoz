# Açık kaynak proje: isimler gizlenmez, hata kayıtları okunur kalsın
-dontobfuscate

# Vosk, JNA üzerinden yerel kitaplığı ada göre çağırır
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** { public *; }
-keep class org.vosk.** { *; }
-dontwarn java.awt.**
