package com.furkan.asistan.car

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import com.furkan.asistan.AppContainer
import com.furkan.asistan.R

/**
 * Android Auto'da Yakamoz bir mesajlaşma kişisi gibi görünür (MessagingStyle bildirimi).
 * Kullanıcı arabada bu sohbete sesle cevap verir → komut Yakamoz'a gider → cevap yeni mesaj olarak gelir ve
 * Android Auto onu sesli okur. Mesajlar yalnızca RAM'de tutulur.
 */
object CarChat {
    private const val TAG = "Asistan"
    private const val CHANNEL = "yakamoz_car"
    private const val NOTIF_ID = 4242
    const val KEY_REPLY = "yakamoz_reply"
    const val ACTION_REPLY = "com.yakamoz.app.CAR_REPLY"
    const val ACTION_READ = "com.yakamoz.app.CAR_READ"

    private data class Msg(val text: String, val fromUser: Boolean, val time: Long)
    private val messages = ArrayDeque<Msg>()

    private val me = Person.Builder().setName("Sen").setKey("me").build()
    private val yakamoz = Person.Builder().setName("Yakamoz").setKey("yakamoz").setBot(true).build()

    /** Arabaya binince: sohbeti başlat */
    fun start(context: Context) {
        synchronized(messages) { messages.clear() }
        addAssistant(context, "Yakamoz hazır. Bu mesaja cevap vererek bana komut verebilirsin.")
    }

    fun addAssistant(context: Context, text: String) = add(context, Msg(text.ifBlank { "Tamam." }, false, System.currentTimeMillis()))
    fun addUser(context: Context, text: String) = add(context, Msg(text, true, System.currentTimeMillis()))

    private fun add(context: Context, m: Msg) {
        synchronized(messages) {
            messages.addLast(m)
            while (messages.size > 8) messages.removeFirst()
        }
        post(context, alert = !m.fromUser)
    }

    fun clear(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIF_ID)
    }

    private fun post(context: Context, alert: Boolean) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Yakamoz araba sohbeti", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Android Auto'da Yakamoz ile mesajlaşma"
            })
        }
        val style = NotificationCompat.MessagingStyle(me).setConversationTitle(null).setGroupConversation(false)
        synchronized(messages) { messages.forEach { style.addMessage(it.text, it.time, if (it.fromUser) me else yakamoz) } }

        val replyIntent = Intent(context, CarReplyReceiver::class.java).setAction(ACTION_REPLY)
        val replyPi = PendingIntent.getBroadcast(context, 1, replyIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
        val remote = RemoteInput.Builder(KEY_REPLY).setLabel("Yakamoz'a söyle").build()
        val reply = NotificationCompat.Action.Builder(R.drawable.ic_send, "Cevapla", replyPi)
            .addRemoteInput(remote)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .build()
        val readPi = PendingIntent.getBroadcast(context, 2, Intent(context, CarReplyReceiver::class.java).setAction(ACTION_READ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val read = NotificationCompat.Action.Builder(R.drawable.ic_close, "Okundu", readPi)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(false)
            .build()

        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_asistan)
            .setStyle(style)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOnlyAlertOnce(!alert)
            .addAction(reply)
            .addInvisibleAction(read)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(NOTIF_ID, n) }
            .onFailure { Log.w(TAG, "araba sohbeti bildirimi gösterilemedi", it) }
    }
}

/** Android Auto'dan gelen sesli cevap → Yakamoz komutu */
class CarReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AppContainer.init(context)
        if (intent.action == CarChat.ACTION_READ) return
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(CarChat.KEY_REPLY)?.toString()?.trim()
        if (text.isNullOrEmpty()) return
        CarChat.addUser(context, text)
        // Cevap uzun sürebilir (internet); alıcıyı bekletmeden işle, cevap gelince bildirim güncellenir
        AppContainer.engine.handleExternal(text) { reply -> CarChat.addAssistant(context, reply) }
    }
}
