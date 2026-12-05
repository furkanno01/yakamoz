package com.furkan.asistan.wakeword

import android.content.Context
import android.os.StatFs
import android.util.Log
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Vosk küçük Türkçe modeli (~35 MB, Apache 2.0). APK'ya gömmek yerine ilk açılışta bir kez indirilir
 * (TECHNOLOGY_DECISIONS §1; telefonda yer kısıtlı olduğu için yalnızca uyandırma kelimesi açılınca).
 */
class VoskModelManager(private val context: Context) {

    val modelDir: File get() = File(context.filesDir, MODEL_NAME)
    private val marker: File get() = File(modelDir, ".ok")

    fun isReady(): Boolean = marker.exists() ||
        // Önceki sürüm modeli indirip yanlışlıkla reddettiyse tekrar indirmeye gerek yok
        (File(modelDir, "final.mdl").exists() && File(modelDir, "HCLr.fst").exists()).also { if (it) marker.writeText("ok") }

    fun download(onProgress: (Int) -> Unit) {
        val freeMb = StatFs(context.filesDir.path).availableBytes / (1024 * 1024)
        if (freeMb < 150) throw IOException("Telefonda yeterli yer yok ($freeMb MB boş, en az 150 MB gerekli).")

        val zip = File(context.cacheDir, "$MODEL_NAME.zip")
        val conn = (URL(URL_STR).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 30_000
        }
        try {
            if (conn.responseCode !in 200..299) throw IOException("İndirme hatası (${conn.responseCode})")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: 36_000_000L
            conn.inputStream.use { input ->
                zip.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var read = 0L
                    var lastPct = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        read += n
                        val pct = (read * 100 / total).toInt().coerceAtMost(99)
                        if (pct != lastPct) { lastPct = pct; onProgress(pct) }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }

        modelDir.deleteRecursively()
        unzip(zip, context.filesDir)
        zip.delete()
        // Yeni düzen: am/final.mdl + conf/; eski düzen (Türkçe küçük model): final.mdl kökte
        if (!File(modelDir, "am/final.mdl").exists() && !File(modelDir, "final.mdl").exists()) {
            throw IOException("Model dosyaları beklenen yerde değil.")
        }
        marker.writeText("ok")
        onProgress(100)
        Log.i(TAG, "Vosk modeli hazır: $modelDir")
    }

    private fun unzip(zip: File, target: File) {
        val root = target.canonicalPath
        ZipInputStream(zip.inputStream().buffered()).use { zis ->
            while (true) {
                val e = zis.nextEntry ?: break
                val out = File(target, e.name)
                // Zip slip koruması
                if (!out.canonicalPath.startsWith(root + File.separator)) throw IOException("Geçersiz zip girdisi: ${e.name}")
                if (e.isDirectory) out.mkdirs()
                else {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { zis.copyTo(it) }
                }
            }
        }
    }

    companion object {
        const val TAG = "Asistan"
        const val MODEL_NAME = "vosk-model-small-tr-0.3"
        private const val URL_STR = "https://alphacephei.com/vosk/models/$MODEL_NAME.zip"
    }
}
