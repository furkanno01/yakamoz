package com.furkan.asistan.integration

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Sadece Intent ile yapılamayan işlemler için (SECURITY.md §5).
 * Beyaz liste: Samsung Saat (alarm kapatma), WhatsApp ("Gönder" butonu), Spotify (sonuca dokunup çalma) — accessibility_service_config.xml.
 * Yalnızca asistan bir görev başlattığında çalışır; şifre alanı içeren ekranlarda hiçbir işlem yapmaz.
 */
class AssistantAccessibilityService : AccessibilityService() {

    enum class Result { DONE, ALREADY, NOT_FOUND, NOT_ENABLED }

    /** Tek seferlik otomasyon görevi */
    private abstract class Task(val pkg: String, val deadline: Long, val backWhenDone: Boolean = true) {
        val done = CountDownLatch(1)
        @Volatile var result: Result = Result.NOT_FOUND
        /** null = henüz bulunamadı, tekrar dene */
        abstract fun attempt(root: AccessibilityNodeInfo): Result?
    }

    private val main = Handler(Looper.getMainLooper())

    override fun onServiceConnected() { instance = this; Log.i(TAG, "Erişilebilirlik servisi bağlandı") }

    override fun onUnbind(intent: android.content.Intent?): Boolean { instance = null; return super.onUnbind(intent) }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val task = pending ?: return
        if (event?.packageName?.toString() != task.pkg) return
        tryTask(task)
    }

    private fun tryTask(task: Task) {
        if (pending !== task) return
        if (System.currentTimeMillis() > task.deadline) { finish(task, Result.NOT_FOUND); return }
        val root = rootInActiveWindow
        if (root != null && root.packageName?.toString() == task.pkg) {
            if (collect(root) { it.isPassword }.isNotEmpty()) { finish(task, Result.NOT_FOUND); return }
            val r = runCatching { task.attempt(root) }.getOrNull()
            if (r != null) { finish(task, r); return }
        }
        main.postDelayed({ tryTask(task) }, 300)
    }

    private fun finish(task: Task, r: Result) {
        if (pending !== task) return
        pending = null
        task.result = r
        task.done.countDown()
        // Asistana geri dön (müzik gibi görevlerde uygulamada kal)
        if (task.backWhenDone) main.postDelayed({ backIfIn(task.pkg) }, if (r == Result.DONE) 700 else 200)
    }

    /** P1-20: GERİ tuşuna yalnızca görevin uygulaması hâlâ öndeyse bas (başka uygulamada form kapanmasın). */
    private fun backIfIn(pkg: String) {
        val top = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
        if (top == pkg) performGlobalAction(GLOBAL_ACTION_BACK)
        else Log.i(TAG, "geri tuşu atlandı (önde: $top)")
    }

    // ---- görevler ----

    /**
     * P0-1: Satırın TÜM metni (saat + ÖÖ/ÖS işareti ayrı düğümde olabilir) AlarmTimeMatcher ile kontrol edilir;
     * 19:30 istenirken 07:30 kapatılmaz. Aynı saatte birden çok satır varsa açık olan kapatılır.
     */
    private class AlarmOffTask(val hour: Int, val minute: Int, val is24h: Boolean, deadline: Long) : Task(CLOCK_PACKAGE, deadline) {
        override fun attempt(root: AccessibilityNodeInfo): Result? {
            var sawOff = false
            val seen = mutableListOf<AccessibilityNodeInfo>()
            for (t in collect(root) { n -> AlarmTimeMatcher.hasMinute(nodeText(n), minute) }) {
                val (toggle, row) = findToggleRow(t) ?: continue
                if (seen.any { it == toggle }) continue
                seen += toggle
                val rowText = collect(row) { true }.joinToString(" ") { nodeText(it) }
                if (!AlarmTimeMatcher.matches(rowText, hour, minute, is24h)) continue
                if (!toggle.isChecked) { sawOff = true; continue }
                val ok = toggle.performAction(AccessibilityNodeInfo.ACTION_CLICK) ||
                    clickableAncestor(toggle)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                if (ok) { Log.i(TAG, "alarm %02d:%02d kapatıldı".format(hour, minute)); return Result.DONE }
            }
            if (collect(root) { it.isCheckable }.isNotEmpty()) {
                // Açık alarmların saatleri (tek saatli satırlar; uyku planı gibi iki saatli satırları hariç tut)
                lastOnAlarms = collect(root) { it.isCheckable && it.isChecked }.mapNotNull { tg ->
                    var p: AccessibilityNodeInfo? = tg
                    repeat(3) { p = p?.parent ?: p }
                    val txt = p?.let { r -> collect(r) { true }.joinToString(" ") { nodeText(it) } } ?: return@mapNotNull null
                    Regex("(?<!\\d)(\\d{1,2})[:.](\\d{2})(?!\\d)").findAll(txt).map { it.value }.distinct().toList().singleOrNull()
                }.distinct()
            }
            if (!dumped && collect(root) { it.isCheckable }.isNotEmpty()) {
                // Teşhis: Saat ekranındaki satırlar ve anahtar durumları (bir kez)
                dumped = true
                val rows = collect(root) { it.isCheckable }.map { tg ->
                    var p: AccessibilityNodeInfo? = tg
                    repeat(3) { p = p?.parent ?: p }
                    val txt = p?.let { r -> collect(r) { true }.map { nodeText(it) }.filter { it.isNotBlank() }.distinct().joinToString(" | ") } ?: ""
                    "[${if (tg.isChecked) "AÇIK" else "kapalı"}] ${txt.take(120)}"
                }
                Log.i(TAG, "alarm ekranı (aranan %02d:%02d, 24s=$is24h, sonuç=${if (sawOff) "kapalı" else "yok"}): ".format(hour, minute) + rows.joinToString("  ;;  "))
            }
            return if (sawOff) Result.ALREADY else null
        }
        private var dumped = false
    }

    /** wa.me ile açılan sohbette hazır metni "Gönder" butonuyla gönderir. */
    private class WhatsAppSendTask(val expectedText: String, deadline: Long) : Task(WHATSAPP_PACKAGE, deadline) {
        override fun attempt(root: AccessibilityNodeInfo): Result? {
            // Metin kutusunda bizim metnimiz olmalı (yanlış sohbete göndermeyi engeller)
            val input = collect(root) { it.isEditable }.firstOrNull() ?: return null
            if (input.text?.toString()?.trim() != expectedText.trim()) return null
            val send = root.findAccessibilityNodeInfosByViewId("$WHATSAPP_PACKAGE:id/send").firstOrNull()
                ?: collect(root) { n -> n.contentDescription?.toString()?.lowercase() in SEND_LABELS }.firstOrNull()
                ?: return null
            val ok = send.performAction(AccessibilityNodeInfo.ACTION_CLICK) ||
                clickableAncestor(send)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            if (ok) Log.i(TAG, "WhatsApp mesajı gönderildi")
            return if (ok) Result.DONE else null
        }
    }

    /**
     * Spotify arama sonuçlarında sorguya uyan ilk sonuca dokunur; açılan sayfada "Çal" düğmesine basar.
     * Çalmaya başladığını medya oturumundan anlar (isPlaying).
     */
    private class SpotifyPlayTask(val query: String, val canVerify: Boolean, val isPlaying: () -> Boolean, deadline: Long) :
        Task(SPOTIFY_PACKAGE, deadline, backWhenDone = false) {
        private var step = 0
        private var lastClick = 0L
        private val started = System.currentTimeMillis()
        private var loggedScreen = false
        /** Eski şarkının durduğu görüldü mü: bundan sonra "çalıyor" = bizim başlattığımız (aynı şarkı yeniden istense bile) */
        private var sawStopped = false

        override fun attempt(root: AccessibilityNodeInfo): Result? {
            val playing = isPlaying()
            if (!playing) sawStopped = true
            if (step > 0 && playing && (sawStopped || System.currentTimeMillis() - lastClick > 2500)) { Log.i(TAG, "spotify: çalıyor (adım $step)"); return Result.DONE }
            // Bildirim erişimi yoksa çaldığı doğrulanamaz: "Çal"a basıldıysa yeterli
            if (!canVerify && step == 2 && System.currentTimeMillis() - lastClick > 800) return Result.DONE
            if (System.currentTimeMillis() - lastClick < 1200) return null
            val q = fold(query)
            val texts = collect(root) { n -> !n.isEditable && !n.text.isNullOrBlank() }
            val all = texts.map { fold(it.text.toString()) }
            if (step == 0) {
                // Arama kutusunda bizim sorgumuz olmalı ve "son aramalar" listesi değil sonuçlar görünmeli
                val box = collect(root) { it.isEditable }.firstOrNull()
                val boxText = fold(box?.text?.toString() ?: "")
                val recent = all.any { it.contains("son aramalar") || it.contains("recent searches") || it.contains("son calinanlar") }
                if (!loggedScreen && System.currentTimeMillis() - started > 2500) {
                    loggedScreen = true
                    Log.i(TAG, "spotify ekran: kutu='$boxText' son_aramalar=$recent metinler=${all.take(12)}")
                }
                if (boxText.isNotEmpty() && !similar(boxText, q)) return null
                if (recent || texts.size < 4) return null
                // 1) Sorguya benzeyen ilk sonuç (yazım hatasına toleranslı: "sezan aksu" ≈ "sezen aksu")
                val match = texts.firstOrNull { n -> similar(fold(n.text.toString()), q) }
                var hit = match?.let { if (it.isClickable) it else clickableAncestor(it) }
                // 2) Yoksa (3 sn sonra) Spotify'ın "en iyi sonuç"u: arama kutusunun altındaki ilk satır
                if (hit == null && System.currentTimeMillis() - started > 3000) hit = firstResultRow(root)
                if (hit == null) return null
                val label = fold(collect(hit) { !it.text.isNullOrBlank() }.joinToString(" | ") { it.text.toString() })
                if (hit.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    Log.i(TAG, "spotify: sonuca dokundum (${if (match != null) "eşleşme" else "ilk satır"}): $label")
                    step = 1; lastClick = System.currentTimeMillis()
                }
                return null
            }
            // Sayfadaki çal düğmesi (sanatçı / albüm / çalma listesi sayfası)
            // Alttaki mini oynatıcının "Çal"ı ESKİ şarkıyı başlatır; ekranın alt bölümü hariç tutulur
            val screen = android.graphics.Rect().also { root.getBoundsInScreen(it) }
            val limit = screen.top + screen.height() * 78 / 100
            val play = collect(root) { n ->
                if (android.graphics.Rect().also { n.getBoundsInScreen(it) }.centerY() > limit) return@collect false
                val d = fold(n.contentDescription?.toString() ?: "")
                d == "cal" || d == "play" || d == "oynat" || d.startsWith("cal ") || d.endsWith(" cal") || d.startsWith("play ")
            }.mapNotNull { if (it.isClickable) it else clickableAncestor(it) }.firstOrNull()
            if (play == null) {
                if (step == 1 && System.currentTimeMillis() - lastClick > 3000 && !loggedScreen) {
                    loggedScreen = true
                    Log.i(TAG, "spotify: çal düğmesi yok, açıklamalar=${collect(root) { it.contentDescription != null }.map { it.contentDescription }.take(15)}")
                }
                return null
            }
            if (play.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                Log.i(TAG, "spotify: çal düğmesine bastım (${play.contentDescription})")
                step = 2; lastClick = System.currentTimeMillis()
            }
            return null
        }
    }

    companion object {
        const val TAG = "Asistan"
        const val CLOCK_PACKAGE = "com.sec.android.app.clockpackage"
        const val WHATSAPP_PACKAGE = "com.whatsapp"
        const val SPOTIFY_PACKAGE = "com.spotify.music"

        private fun fold(s: String) = com.furkan.asistan.nlu.TurkishText.foldForMatch(s)

        /** Her sorgu kelimesi metinde (aynısı ya da 1-2 harf farkla) geçiyor mu? */
        private fun similar(text: String, query: String): Boolean {
            if (text.contains(query)) return true
            val words = text.split(' ').filter { it.isNotBlank() }
            val qs = query.split(' ').filter { it.isNotBlank() }
            if (qs.isEmpty() || words.isEmpty() || words.size > qs.size + 6) return false
            return qs.all { qw ->
                val tol = if (qw.length >= 6) 2 else if (qw.length >= 4) 1 else 0
                words.any { w -> com.furkan.asistan.nlu.TurkishText.levenshtein(w, qw) <= tol }
            }
        }

        /** Arama kutusunun altındaki ilk tıklanabilir, metinli satır (Spotify'da "En iyi sonuç"). */
        private fun firstResultRow(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            val box = collect(root) { it.isEditable }.firstOrNull() ?: return null
            val boxRect = android.graphics.Rect().also { box.getBoundsInScreen(it) }
            return collect(root) { n ->
                n.isClickable && !n.isEditable && n.childCount > 0 &&
                    android.graphics.Rect().also { r -> n.getBoundsInScreen(r) }.let { r -> r.top > boxRect.bottom + 10 && r.height() > 60 } &&
                    collect(n) { c -> !c.text.isNullOrBlank() }.isNotEmpty()
            }.minByOrNull { n -> android.graphics.Rect().also { r -> n.getBoundsInScreen(r) }.top }
        }
        private val SEND_LABELS = setOf("gönder", "send")

        @Volatile private var instance: AssistantAccessibilityService? = null
        @Volatile private var pending: Task? = null

        /** Son alarm ekranı özeti: açık alarmların saatleri (null = ekran okunamadı). */
        @Volatile var lastOnAlarms: List<String>? = null

        fun timeRegex(h: Int, m: Int): Regex {
            val mm = "%02d".format(m)
            val hours = setOf(h, if (h > 12) h - 12 else h, if (h == 0) 12 else h)
            val alt = hours.joinToString("|") { "0?$it" }
            return Regex("(?<!\\d)($alt)\\s*[:.]\\s*$mm(?!\\d)")
        }

        fun isEnabled(context: Context): Boolean {
            val expected = ComponentName(context, AssistantAccessibilityService::class.java).flattenToString()
            val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
        }

        /** Arka plan thread'inden çağrılır; ilgili ekran açıldıktan sonra görevi çalıştırır. */
        /** is24h: telefonun saat biçimi (DateFormat.is24HourFormat) — işaretsiz "7:30" bu bilgiyle yorumlanır. */
        fun turnOffAlarm(hour: Int, minute: Int, is24h: Boolean, timeoutMs: Long = 6000): Result {
            lastOnAlarms = null
            return run(timeoutMs) { AlarmOffTask(hour, minute, is24h, it) }
        }

        fun sendWhatsApp(expectedText: String, timeoutMs: Long = 8000) =
            run(timeoutMs) { WhatsAppSendTask(expectedText, it) }

        fun playOnSpotify(query: String, canVerify: Boolean = true, timeoutMs: Long = 12000, isPlaying: () -> Boolean) =
            run(timeoutMs) { SpotifyPlayTask(query, canVerify, isPlaying, it) }

        private fun run(timeoutMs: Long, make: (Long) -> Task): Result {
            val svc = instance ?: return Result.NOT_ENABLED
            val task = make(System.currentTimeMillis() + timeoutMs)
            pending = task
            svc.main.postDelayed({ svc.tryTask(task) }, 600)
            task.done.await(timeoutMs + 1000, TimeUnit.MILLISECONDS)
            if (pending === task) { pending = null; if (task.backWhenDone) svc.main.post { svc.backIfIn(task.pkg) } }
            return task.result
        }

        // ---- ağaç yardımcıları ----

        fun collect(node: AccessibilityNodeInfo, pred: (AccessibilityNodeInfo) -> Boolean): List<AccessibilityNodeInfo> {
            val out = mutableListOf<AccessibilityNodeInfo>()
            fun walk(n: AccessibilityNodeInfo?, depth: Int) {
                if (n == null || depth > 40) return
                if (pred(n)) out += n
                for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
            }
            walk(node, 0)
            return out
        }

        private fun nodeText(n: AccessibilityNodeInfo): String = listOfNotNull(n.text, n.contentDescription).joinToString(" ")

        /**
         * Aynı satırdaki aç/kapa anahtarı ve satır düğümü: birkaç ebeveyn yukarı çık,
         * alt ağaçta tek checkable düğüm ara. (anahtar, satır) döner.
         */
        private fun findToggleRow(node: AccessibilityNodeInfo): Pair<AccessibilityNodeInfo, AccessibilityNodeInfo>? {
            var p: AccessibilityNodeInfo? = node
            repeat(5) {
                p = p?.parent ?: return null
                val row = p!!
                val toggles = collect(row) { it.isCheckable }
                if (toggles.size == 1) return toggles.first() to row
                if (toggles.size > 1) return null
            }
            return null
        }

        private fun clickableAncestor(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            var p = n.parent
            repeat(3) { if (p?.isClickable == true) return p; p = p?.parent }
            return null
        }
    }
}
