package com.furkan.asistan.support

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * "Sorun bildir": uygulamanın KENDİ günlüğünü ve son çökme kaydını tek metin dosyasında paylaşır.
 * Hiçbir şey kendiliğinden gönderilmez; kullanıcı paylaşım ekranından kime göndereceğini seçer.
 */
object Diagnostics {
    private const val TAG = "Asistan"
    @Volatile private var installed = false

    private fun crashFile(c: Context) = File(c.filesDir, "son_cokme.txt")

    fun install(c: Context) {
        if (installed) return
        installed = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { crashFile(c).writeText("${stamp()} iş parçacığı=${t.name}\n${Log.getStackTraceString(e)}") }
            previous?.uncaughtException(t, e)
        }
    }

    fun version(c: Context): String = runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull() ?: "?"

    private fun stamp() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

    /** Arka plan thread'inde çağır */
    fun collect(c: Context): File {
        val s = com.furkan.asistan.AppContainer.settings
        val head = buildString {
            appendLine("Yakamoz ${version(c)} · ${stamp()}")
            appendLine("${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}")
            appendLine("uyandırma=${s.wakeEnabled} (\"${s.wakePhrase}\") ses=${s.ttsEngine ?: "sistem"}")
            appendLine("yapay zekâ: claude=${s.hasClaudeKey} groq=${s.hasGroqKey} gemini=${s.hasApiKey}")
            appendLine("erişilebilirlik=${com.furkan.asistan.integration.AssistantAccessibilityService.isEnabled(c)} " +
                "bildirim=${com.furkan.asistan.integration.NotificationReader.isEnabled(c)} üstte=${android.provider.Settings.canDrawOverlays(c)}")
            crashFile(c).takeIf { it.exists() }?.let { appendLine("\n--- son çökme ---"); appendLine(it.readText()) }
            appendLine("\n--- günlük ---")
        }
        val log = runCatching {
            // İzin gerekmez: Android bir uygulamaya yalnızca kendi satırlarını verir
            val p = ProcessBuilder("logcat", "-d", "-v", "time", "-t", "3000").redirectErrorStream(true).start()
            p.inputStream.bufferedReader().use { it.readText() }
        }.getOrElse { "günlük okunamadı: ${it.message}" }
        return File(c.cacheDir, "gunluk/yakamoz-gunluk.txt").apply { parentFile?.mkdirs(); writeText(head + log) }
    }

    fun shareIntent(c: Context, f: File): Intent {
        val uri = FileProvider.getUriForFile(c, "${c.packageName}.files", f)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "Yakamoz ${version(c)} günlüğü")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newRawUri(null, uri)
        return Intent.createChooser(send, "Günlüğü paylaş")
    }
}
