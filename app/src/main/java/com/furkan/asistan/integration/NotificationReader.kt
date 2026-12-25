package com.furkan.asistan.integration

import android.app.Notification
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.furkan.asistan.nlu.TurkishText
import java.util.concurrent.ConcurrentLinkedDeque

/**
 * Gelen mesaj bildirimlerini kısa süre RAM'de tutar (diske yazmaz, en fazla 2 saat / 60 kayıt).
 * Ayrıca bu izin MediaSessionManager.getActiveSessions için de gereklidir (müzik kontrolü).
 * SECURITY.md §4: içerik yalnızca kullanıcı sorduğunda okunur.
 */
class NotificationReader : NotificationListenerService() {

    data class Message(
        val key: String,
        val pkg: String,
        val sender: String,
        val text: String,
        val time: Long,
        val replyAction: Notification.Action?,
        val isGroup: Boolean,
        /** Grup sohbetinin adı (grup değilse null) */
        val conversation: String? = null,
    ) {
        val appLabel: String get() = APP_LABELS[pkg] ?: "Mesaj"
    }

    override fun onListenerConnected() {
        instance = this
        // Uygulama yeniden başladıysa RAM boştur: çubukta hâlâ duran bildirimleri yeniden oku (sesli duyuru yapmadan)
        val active = runCatching { activeNotifications?.toList() }.getOrNull().orEmpty().sortedBy { it.postTime }
        active.forEach { runCatching { ingest(it, announce = false) } }
        Log.i(TAG, "Bildirim dinleyici bağlandı (${active.size} bildirim yeniden okundu)")
    }
    override fun onListenerDisconnected() { instance = null }

    override fun onNotificationPosted(sbn: StatusBarNotification) = ingest(sbn, announce = true)

    private fun ingest(sbn: StatusBarNotification, announce: Boolean) {
        runCatching { recordForSummary(sbn) }
        if (sbn.packageName !in APP_LABELS) return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        val convTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
        val isGroup = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)

        // MessagingStyle varsa son mesajları tek tek al
        val styled = extras.getParcelableArray(Notification.EXTRA_MESSAGES, Bundle::class.java)
        // (gönderen, metin, zaman). P2-11: MessagingStyle'da gönderen null = kullanıcının kendi mesajı;
        // uygulama gönderenleri dolduruyorsa (en az biri dolu) bunlar karşı tarafa yazılmaz.
        val texts: List<Triple<String, String, Long>> = if (!styled.isNullOrEmpty()) {
            val last = styled.takeLast(3)
            val appSetsSender = last.any { it.getCharSequence("sender") != null }
            last.mapNotNull { b ->
                val s = b.getCharSequence("sender")?.toString()
                if (s == null && appSetsSender) return@mapNotNull null
                val time = b.getLong("time", 0L).takeIf { it > 0 } ?: sbn.postTime
                Triple(s ?: title, b.getCharSequence("text")?.toString() ?: "", time)
            }
        } else listOf(Triple(title, extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: "", sbn.postTime))

        val reply = n.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }
        texts.filter { it.second.isNotBlank() }.forEach { (sender, text, time) ->
            val who = if (isGroup && convTitle != null) "$convTitle ($sender)" else sender
            // Aynı mesajın tekrar eklenmesini önle (bildirim güncellenince eski mesajlar yeniden gelir);
            // aynı kişiden aynı metin farklı zamanda gelirse ("tamam") ayrı mesajdır.
            if (recent.none { it.sender == who && it.text == text && kotlin.math.abs(it.time - time) < 1000 }) {
                recent.addFirst(Message(sbn.key, sbn.packageName, who, text, time, reply, isGroup, if (isGroup) convTitle else null))
            }
        }
        prune()
        // Sürüş modu: yeni mesajı sesli haber ver (yalnızca gerçekten yeni olan son mesaj)
        if (announce) recent.peekFirst()?.takeIf { System.currentTimeMillis() - it.time < 15_000 }?.let { m -> onNewMessage?.invoke(m) }
    }

    /** Bildirim özeti için: başlık + kısa metin (yalnızca RAM, 3 saat / 40 kayıt). Mesaj gövdesi özette okunmaz. */
    private fun recordForSummary(sbn: StatusBarNotification) {
        val n = sbn.notification
        if (sbn.packageName == packageName || sbn.isOngoing) return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.category == Notification.CATEGORY_PROGRESS || n.category == Notification.CATEGORY_TRANSPORT || n.category == Notification.CATEGORY_SERVICE) return
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return
        val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString() }.getOrDefault(sbn.packageName)
        allRecent.removeIf { it.key == sbn.key }
        allRecent.addFirst(Note(sbn.key, sbn.packageName, label, title, text, sbn.postTime))
        val cutoff = System.currentTimeMillis() - 3 * 60 * 60 * 1000
        allRecent.removeIf { it.time < cutoff }
        while (allRecent.size > 40) allRecent.removeLast()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        allRecent.removeIf { it.key == sbn.key }
    }

    private fun prune() {
        val cutoff = System.currentTimeMillis() - 2 * 60 * 60 * 1000
        recent.removeIf { it.time < cutoff }
        while (recent.size > 60) recent.removeLast()
    }

    companion object {
        const val TAG = "Asistan"

        /** Okunabilen uygulamalar (beyaz liste) */
        val APP_LABELS = mapOf(
            "com.whatsapp" to "WhatsApp",
            "com.samsung.android.messaging" to "SMS",
            "com.google.android.apps.messaging" to "SMS",
            "org.telegram.messenger" to "Telegram",
        )

        @Volatile private var instance: NotificationReader? = null
        private val recent = ConcurrentLinkedDeque<Message>()

        data class Note(val key: String, val pkg: String, val app: String, val title: String, val text: String, val time: Long)
        private val allRecent = ConcurrentLinkedDeque<Note>()

        /** Sürüş modunda yeni mesajı haber vermek için (AssistantService bağlar) */
        @Volatile var onNewMessage: ((Message) -> Unit)? = null

        /** Ekranda hâlâ duran bildirimler (kullanıcı kapattıkları düşer) */
        fun notesForSummary(): List<Note> = allRecent.toList()

        /** Bildirimleri uygulamaya göre gruplayıp kısa bir sesli özet yazar (mesaj içerikleri okunmaz). */
        fun summarize(notes: List<Note>): String = NotificationSummary.build(notes.map { NotificationSummary.Item(it.app, it.title, it.pkg in APP_LABELS) })

        fun isEnabled(context: Context): Boolean {
            val cn = ComponentName(context, NotificationReader::class.java).flattenToString()
            val s = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
            return s.split(':').any { it.equals(cn, true) }
        }

        fun settingsIntent() = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)

        /** fromName: kişi adı/takma ad sonucu (boş = herkes); app: "whatsapp" | "sms" | null */
        fun query(fromName: String?, app: String?, limit: Int = 5): List<Message> {
            val f = fromName?.takeIf { TurkishText.foldForMatch(it).isNotBlank() }
            // Saatler önceki mesaj "yeni mesaj" diye okunmasın
            val cutoff = System.currentTimeMillis() - 2 * 60 * 60 * 1000
            return recent.asSequence()
                .filter { it.time >= cutoff }
                .filter { app == null || it.appLabel.equals(app, true) }
                // P0-7: kelime sınırlı eşleşme ("ali" → "Kalinli Alper" değil)
                .filter { m -> f == null || MessageMatch.senderMatches(m.sender, f) }
                .take(limit).toList()
        }

        /** Son [withinMs] içinde mesaj atan, bildirimi hâlâ duran ve yanıtlanabilen kişiler (grup hariç), en yenisi önce. */
        fun freshReplySenders(withinMs: Long = 10 * 60 * 1000): List<String> {
            val now = System.currentTimeMillis()
            return recent.asSequence()
                .filter { !it.isGroup && it.replyAction != null && now - it.time < withinMs }
                .filter { isActive(it.key) != false }
                .map { it.sender }.distinct().toList()
        }

        /** Bildirim hâlâ duruyor mu? null = bilinmiyor (dinleyici bağlı değil). */
        fun isActive(key: String): Boolean? = instance?.let { svc ->
            runCatching { svc.activeNotifications?.any { it.key == key } }.getOrNull()
        }

        /** Bildirimdeki "Yanıtla" aksiyonuyla cevap gönderir (Accessibility gerekmez). */
        fun reply(context: Context, m: Message, text: String): Boolean {
            val action = m.replyAction ?: return false
            val inputs = action.remoteInputs ?: return false
            val intent = Intent()
            val bundle = Bundle()
            inputs.forEach { bundle.putCharSequence(it.resultKey, text) }
            RemoteInput.addResultsToIntent(inputs, intent, bundle)
            return runCatching { action.actionIntent.send(context, 0, intent); true }
                .onFailure { Log.w(TAG, "yanıt gönderilemedi", it) }.getOrDefault(false)
        }

        fun mediaControllers(context: Context): List<MediaController> = runCatching {
            context.getSystemService(MediaSessionManager::class.java)
                .getActiveSessions(ComponentName(context, NotificationReader::class.java))
        }.getOrElse { emptyList() }
    }
}
