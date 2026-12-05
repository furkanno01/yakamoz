package com.furkan.asistan.conversation

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Konuşma geçmişi: uygulamanın özel klasöründe (files/gecmis.txt) tutulur.
 * Uygulama kapanınca sohbet kaybolmasın ve hata ayıklarken ne söylendiği görülebilsin diye.
 * Satır biçimi: zaman \t S(en)/A(sistan) \t kaynak \t metin
 * En fazla MAX_LINES satır tutulur; dosya telefondan dışarı çıkmaz.
 */
class HistoryLog(context: Context, private val retentionDays: () -> Int = { 30 }) {
    private val file = File(context.filesDir, "gecmis.txt")
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    /** Disk yazımı ana thread'i bekletmesin (ANR denetimi): tek iş parçacıklı sıra. */
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "HistoryLog").apply { isDaemon = true } }

    fun append(msg: ChatMessage) = io.execute { appendNow(msg) }

    @Synchronized
    private fun appendNow(msg: ChatMessage) {
        if (retentionDays() <= 0) return // "kaydetme" seçili
        runCatching {
            val line = listOf(
                fmt.format(Date()),
                if (msg.fromUser) "S" else "A",
                msg.source.replace('\t', ' '),
                msg.text.replace('\n', ' ').replace('\t', ' '),
            ).joinToString("\t")
            file.appendText(line + "\n")
            if (file.length() > 200_000) trim()
            if (System.currentTimeMillis() - lastPrune > 6 * 3_600_000L) pruneNow()
        }
    }

    @Synchronized
    fun loadRecent(n: Int = 40): List<ChatMessage> = runCatching {
        if (!file.exists()) return emptyList()
        file.readLines().takeLast(n).mapNotNull { l ->
            val p = l.split('\t')
            if (p.size < 4) null else ChatMessage(p[1] == "S", p[3], p[2])
        }
    }.getOrDefault(emptyList())

    fun clear() = io.execute { synchronized(this) { runCatching { file.delete() } } }

    @Volatile private var lastPrune = 0L

    /** Saklama süresinden eski satırları siler (0 gün = hepsini sil). */
    fun prune() = io.execute { synchronized(this) { pruneNow() } }

    private fun pruneNow() {
        lastPrune = System.currentTimeMillis()
        runCatching {
            if (!file.exists()) return
            val days = retentionDays()
            if (days <= 0) { file.delete(); return }
            val lines = file.readLines()
            val keep = keepLines(lines, System.currentTimeMillis(), days)
            if (keep.size != lines.size) file.writeText(if (keep.isEmpty()) "" else keep.joinToString("\n", postfix = "\n"))
        }
    }

    private fun trim() {
        val lines = file.readLines()
        if (lines.size > MAX_LINES) file.writeText(lines.takeLast(MAX_LINES).joinToString("\n", postfix = "\n"))
    }

    companion object {
        const val MAX_LINES = 1000

        /** Saf fonksiyon (birim testli): [days] günden yeni satırlar. Tarihi okunamayan satır atılır. */
        fun keepLines(lines: List<String>, nowMs: Long, days: Int): List<String> {
            val f = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            val cutoff = nowMs - days * 86_400_000L
            return lines.filter { l ->
                val t = runCatching { f.parse(l.substringBefore('\t'))?.time }.getOrNull() ?: return@filter false
                t >= cutoff
            }
        }
    }
}
