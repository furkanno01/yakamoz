package com.furkan.asistan.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.UserManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.provider.Settings
import android.util.Log
import com.furkan.asistan.AppContainer
import com.furkan.asistan.R
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Calendar

/**
 * Çalan alarm: ses (yavaşça yükselir), titreşim, tam ekran. Kapatma yolları: ekran, bildirim, "alarmı kapat" demek.
 * 5 dakika dokunulmazsa kendiliğinden 5 dakika ertelenir (en çok 3 kez), sonra "kaçan alarm" bildirimi bırakır.
 */
class AlarmService : Service() {
    data class Ringing(val hm: String, val label: String, val snoozes: Int, val since: Long = System.currentTimeMillis())

    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var wake: PowerManager.WakeLock? = null
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attrs).setOnAudioFocusChangeListener { }.build()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            RING -> ring(Ringing(intent.getStringExtra("hm") ?: "", intent.getStringExtra("label") ?: "", intent.getIntExtra("snoozes", 0)))
            SNOOZE -> if (snoozeCurrent(this, intent.getIntExtra("minutes", 10)) == null) stopSelf()
            STOP -> if (!dismiss(this)) stopSelf()
            else -> if (ringing.value == null) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun ring(r: Ringing) {
        ringing.value = r
        instance = this
        val n = notification(r)
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED) else startForeground(NOTIF, n)
        wake?.let { runCatching { it.release() } }
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "yakamoz:alarm").apply { acquire(RING_MS + 30_000) }
        runCatching { audio.requestAudioFocus(focus) }
        startSound()
        startVibration()
        main.removeCallbacksAndMessages(null)
        startedAt = System.currentTimeMillis()
        main.post(volumeTick)
        // Ekran kapalı/kilitliyken tam ekran bildirimi alarm ekranını kendisi açar. Telefon kullanılırken yalnızca üstte
        // görünür: o zaman ekranı biz açarız. Bildirim herhangi bir nedenle açamadıysa 1,5 sn sonra yine biz açarız.
        val inUse = getSystemService(PowerManager::class.java).isInteractive && !getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
        if (inUse) openScreen() else main.postDelayed({ if (!AlarmActivity.visible) { Log.i(TAG, "alarm ekranı açılmadı, doğrudan açılıyor"); openScreen() } }, 1_500)
        main.postDelayed({ timeout() }, RING_MS)
    }

    private fun openScreen() { if (ringing.value != null && Settings.canDrawOverlays(this)) runCatching { startActivity(screen(this)) } }

    // ---- ses ----

    private fun startSound() {
        player?.let { runCatching { it.release() } }
        val own = Uri.parse("android.resource://$packageName/${R.raw.yakamoz_alarm}")
        // Telefonun sesi kilit açılmadan okunamayabilir ya da silinmiş olabilir: her durumda kendi melodimize düş
        val phone = if (Alarms.sound(this) == "phone") RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM) else null
        player = listOfNotNull(phone, own).firstNotNullOfOrNull { uri ->
            runCatching {
                MediaPlayer().apply {
                    setAudioAttributes(attrs); setDataSource(this@AlarmService, uri); isLooping = true
                    setVolume(0f, 0f); prepare(); start()
                    setOnErrorListener { _, what, extra -> Log.e(TAG, "alarm sesi hatası $what/$extra"); false }
                }
            }.onFailure { Log.w(TAG, "alarm sesi açılamadı: $uri", it) }.getOrNull()
        }
        if (player == null) Log.e(TAG, "alarm sesi hiç açılamadı, yalnız titreşim")
    }

    private var startedAt = 0L

    /** 25 saniyede yavaşça yükselir; "Hey Yakamoz" denip dinlenirken ya da telefon görüşmesinde kısılır. */
    private val volumeTick = object : Runnable {
        override fun run() {
            if (ringing.value == null) return
            val t = (System.currentTimeMillis() - startedAt) / 25_000f
            val ramp = if (Alarms.gradual(this@AlarmService)) (0.12f + 0.88f * t * t).coerceIn(0f, 1f) else 1f
            val quiet = AppContainer.busy || audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_IN_COMMUNICATION
            val v = if (quiet) minOf(ramp, 0.08f) else ramp
            runCatching { player?.setVolume(v, v) }
            main.postDelayed(this, 250)
        }
    }

    private fun startVibration() = runCatching {
        getSystemService(VibratorManager::class.java).defaultVibrator.vibrate(
            VibrationEffect.createWaveform(longArrayOf(0, 500, 300, 500, 1400), 0),
            VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
    }

    private fun timeout() {
        val r = ringing.value ?: return
        if (r.snoozes < 3) { Log.i(TAG, "alarm cevapsız, 5 dk ertelendi"); snoozeCurrent(this, 5) }
        else { AlarmReceiver.notifyMissed(this, listOf(Alarm(0, 0, 0, 0, 0, r.label).let { a -> a.copy(hour = r.hm.substringBefore(':').toIntOrNull() ?: 0, minute = r.hm.substringAfter(':').toIntOrNull() ?: 0) })); end() }
    }

    private fun end() {
        ringing.value = null
        main.removeCallbacksAndMessages(null)
        player?.let { runCatching { it.stop() }; it.release() }; player = null
        runCatching { getSystemService(VibratorManager::class.java).defaultVibrator.cancel() }
        runCatching { audio.abandonAudioFocusRequest(focus) }
        wake?.let { runCatching { if (it.isHeld) it.release() } }; wake = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (ringing.value != null && instance === this) end()
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun notification(r: Ringing): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Alarm", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Çalan alarm"; setSound(null, null); enableVibration(false); lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
        fun act(code: Int, action: String, minutes: Int = 0) = PendingIntent.getService(this, code,
            Intent(this, AlarmService::class.java).setAction(action).putExtra("minutes", minutes), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val full = PendingIntent.getActivity(this, 70, screen(this), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_alarm)
            .setContentTitle("Alarm ${r.hm}")
            .setContentText(r.label.ifBlank { "Kapatmak ya da ertelemek için dokun" })
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setContentIntent(full).setFullScreenIntent(full, true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(Notification.Action.Builder(null, "10 dk ertele", act(72, SNOOZE, 10)).build())
            .addAction(Notification.Action.Builder(null, "Kapat", act(73, STOP)).build())
            .build()
    }

    companion object {
        private const val TAG = "Asistan"
        private const val CHANNEL = "yakamoz_alarm"
        private const val NOTIF = 4300
        const val RING = "com.yakamoz.app.ALARM_RING"
        const val STOP = "com.yakamoz.app.ALARM_STOP"
        const val SNOOZE = "com.yakamoz.app.ALARM_SNOOZE"
        private const val RING_MS = 5 * 60_000L

        /** Şu an çalan alarm (null = çalmıyor) */
        val ringing = MutableStateFlow<Ringing?>(null)
        @Volatile private var instance: AlarmService? = null

        private fun screen(c: Context) = Intent(c, AlarmActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)

        private fun finishRinging() {
            val s = instance
            ringing.value = null
            if (s != null) {
                runCatching { s.player?.setVolume(0f, 0f) } // çalar kapanırken bile anında sussun
                s.main.post { s.end() }
            }
        }

        /** Kapat. true = gerçekten çalıyordu */
        fun dismiss(c: Context, byVoice: Boolean = false): Boolean {
            if (ringing.value == null) return false
            finishRinging()
            Log.i(TAG, "alarm kapatıldı (${if (byVoice) "ses" else "dokunma"})")
            // İsteğe bağlı: sabah alarmı kapanınca gün özeti (hava, takvim, hatırlatmalar)
            val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            if (!byVoice && Alarms.briefing(c) && h in 4..11 && c.getSystemService(UserManager::class.java).isUserUnlocked) {
                val app = c.applicationContext
                Handler(Looper.getMainLooper()).postDelayed({
                    runCatching { AppContainer.init(app); AppContainer.engine.runAutomatic("⏰ Günaydın", "günaydın") }
                }, 1200)
            }
            return true
        }

        /** Çalan alarmı ertele. Dönen değer: yeni saat ya da null (çalan alarm yok) */
        fun snoozeCurrent(c: Context, minutes: Int): String? {
            val r = ringing.value ?: return null
            val at = System.currentTimeMillis() + minutes.coerceIn(1, 120) * 60_000L
            val cal = Calendar.getInstance().apply { timeInMillis = at }
            // Saniyesi korunan tek seferlik alarm: "10 dk" gerçekten 10 dakika
            SnoozeStore.schedule(c, at, r.copy(snoozes = r.snoozes + 1))
            finishRinging()
            return AlarmTime.hm(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
        }
    }
}
