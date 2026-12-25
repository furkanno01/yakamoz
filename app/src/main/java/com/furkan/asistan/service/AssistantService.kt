package com.furkan.asistan.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.furkan.asistan.AppContainer
import com.furkan.asistan.conversation.Phase
import com.furkan.asistan.ui.MainActivity
import com.furkan.asistan.wakeword.VoskModelManager
import com.furkan.asistan.wakeword.WakeWordDetector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Mikrofon tipli foreground service (ARCHITECTURE §2 bileşen 1, §6.2).
 * Uyandırma kelimesini dinler; algılayınca ConversationEngine oturumunu başlatır.
 * Oturum sürerken kendi kaydını bırakır, bitince devam eder. Mikrofon açıkken kalıcı bildirim gösterir.
 */
class AssistantService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var detector: WakeWordDetector? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AppContainer.init(this)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                AppContainer.settings.wakeEnabled = false
                stopSelf(); return START_NOT_STICKY
            }
            ACTION_TALK -> main.post { AppContainer.engine.startSession(greet = true) }
        }
        try {
            startForeground(NOTIF_ID, buildNotification("\"${AppContainer.settings.wakePhrase}\" diye seslen"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: Exception) {
            // Arka plandan başlatma kısıtı (Android 14+): kullanıcı uygulamayı açınca tekrar denenir
            Log.w(TAG, "Foreground service başlatılamadı", e)
            stopSelf(); return START_NOT_STICKY
        }
        startDetectorIfNeeded()
        return START_STICKY
    }

    private fun startDetectorIfNeeded() {
        if (detector != null) return
        val models = VoskModelManager(this)
        if (!models.isReady()) { Log.w(TAG, "Vosk modeli yok, servis duruyor"); stopSelf(); return }
        val engine = AppContainer.engine
        val d = WakeWordDetector(models.modelDir.path, AppContainer.settings.wakePhrase) {
            main.post {
                if (!engine.isBusy) engine.startSession(greet = true)
                // Oturum başlamadıysa (ör. ses tanıma yok) dinlemeye geri dön
                main.postDelayed({ if (!engine.isBusy) detector?.setPaused(false) }, 1500)
            }
        }
        detector = d
        d.start()

        // Oturum mikrofonu kullanırken bekle, bitince devam et
        scope.launch {
            // Yalnızca meşgul/boş değişince (her kısmi sözcükte bildirim yenilenmesin)
            engine.state.map { it.sessionActive || it.phase != Phase.IDLE }.distinctUntilChanged().collect { busy ->
                d.setPaused(busy)
                notify(if (busy) "Konuşuyoruz…" else "\"${AppContainer.settings.wakePhrase}\" diye seslen")
            }
        }
        Log.i(TAG, "Wake word servisi başladı: '${AppContainer.settings.wakePhrase}'")
    }

    override fun onDestroy() {
        scope.cancel()
        detector?.let { Log.i(TAG, "Wake word servisi durdu. Vosk'a verilen ses: ${it.voskFedMs / 1000} sn, algılama: ${it.detections}") }
        detector?.stop()
        detector = null
        super.onDestroy()
    }

    // ---- bildirim ----

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Yakamoz dinliyor", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Mikrofon açıkken gösterilir"
                setShowBadge(false)
            }
        )
    }

    private fun notify(text: String) =
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(this, 1, Intent(this, AssistantService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val talk = PendingIntent.getService(this, 2, Intent(this, AssistantService::class.java).setAction(ACTION_TALK), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(com.furkan.asistan.R.drawable.ic_stat_asistan)
            .setContentTitle("Yakamoz dinliyor")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Konuş", talk).build())
            .addAction(Notification.Action.Builder(null, "Durdur", stop).build())
            .build()
    }

    companion object {
        const val TAG = "Asistan"
        private const val CHANNEL_ID = "asistan_listening"
        private const val NOTIF_ID = 42
        const val ACTION_STOP = "com.furkan.asistan.STOP"
        const val ACTION_TALK = "com.furkan.asistan.TALK"
        const val ACTION_START = "com.furkan.asistan.START"

        /** Uygulama ön plandayken çağrılmalı (Android 14+ mikrofon servisi kısıtı). */
        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, AssistantService::class.java).setAction(ACTION_START))

        fun stop(context: Context) { context.stopService(Intent(context, AssistantService::class.java)) }
    }
}
