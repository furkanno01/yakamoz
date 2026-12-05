package com.furkan.asistan.context

import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.furkan.asistan.AppContainer
import com.furkan.asistan.car.CarChat
import com.furkan.asistan.integration.NotificationReader
import com.furkan.asistan.tools.ToolResult

/**
 * Olaylar: kulaklık takıldı, şarja takıldı, arabaya binildi (Android Auto / araç modu ya da arabanın Bluetooth'u).
 * Olaya bağlı rutin varsa çalıştırır. Arabadayken sürüş modu açılır: kısa cevaplar, gelen mesajı sorma, Android Auto sohbeti.
 * Uygulama süreci yaşadığı sürece çalışır ("Hey Yakamoz" servisi açıkken süreç hep ayaktadır).
 */
object ContextTriggers {
    private const val TAG = "Asistan"
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var started = false
    @Volatile var inCar = false; private set
    private val lastFired = mutableMapOf<TriggerMatch.Event, Long>()
    private var startedAt = 0L

    fun start(context: Context) {
        if (started) return
        started = true
        startedAt = System.currentTimeMillis()
        val app = context.applicationContext

        // Şarj ve araç modu (Android Auto bağlanınca telefon araç moduna geçer)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(UiModeManager.ACTION_ENTER_CAR_MODE)
            addAction(UiModeManager.ACTION_EXIT_CAR_MODE)
        }
        ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    Intent.ACTION_POWER_CONNECTED -> fire(app, TriggerMatch.Event.CHARGER)
                    UiModeManager.ACTION_ENTER_CAR_MODE -> enterCar(app, "araç modu")
                    UiModeManager.ACTION_EXIT_CAR_MODE -> exitCar("araç modu bitti")
                }
            }
        }, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        // Kulaklık / arabanın Bluetooth'u
        val am = app.getSystemService(AudioManager::class.java)
        am.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
                // Kayıt anında mevcut cihazlar da bildirilir; onlar olay sayılmaz
                if (System.currentTimeMillis() - startedAt < 3000) return
                added.filter { it.isSink }.forEach { d ->
                    val name = d.productName?.toString().orEmpty()
                    when {
                        isCarDevice(name) -> enterCar(app, "Bluetooth: $name")
                        d.type in HEADSET_TYPES -> fire(app, TriggerMatch.Event.HEADSET)
                    }
                }
            }
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
                if (removed.any { it.isSink && isCarDevice(it.productName?.toString().orEmpty()) }) exitCar("araba Bluetooth'u ayrıldı")
            }
        }, main)

        // Sürüş modunda gelen mesajı haber ver
        NotificationReader.onNewMessage = { m -> main.post { announceMessage(m) } }
        AppContainer.assistant.gemini.drivingMode = { inCar && AppContainer.settings.drivingMode }
        val ui = app.getSystemService(UiModeManager::class.java)
        if (ui.currentModeType == android.content.res.Configuration.UI_MODE_TYPE_CAR) enterCar(app, "açılışta araç modu")
        Log.i(TAG, "bağlam tetikleyicileri hazır")
    }

    private fun isCarDevice(name: String): Boolean {
        val car = AppContainer.settings.carBtName.trim()
        return car.isNotEmpty() && name.isNotEmpty() && name.contains(car, ignoreCase = true)
    }

    private fun enterCar(context: Context, why: String) {
        if (!AppContainer.settings.drivingMode) return
        if (inCar) return
        inCar = true
        Log.i(TAG, "sürüş modu açık ($why)")
        // Arabanın Bluetooth adını öğren (bir kere): araç modundayken bağlı Bluetooth ses cihazı
        if (AppContainer.settings.carBtName.isBlank()) {
            context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }?.productName?.toString()
                ?.takeIf { it.isNotBlank() }?.let { AppContainer.settings.carBtName = it; Log.i(TAG, "araba Bluetooth adı öğrenildi") }
        }
        CarChat.start(context)
        fire(context, TriggerMatch.Event.CAR)
    }

    private fun exitCar(why: String) {
        if (!inCar) return
        inCar = false
        Log.i(TAG, "sürüş modu kapandı ($why)")
    }

    private fun fire(context: Context, event: TriggerMatch.Event) {
        val now = System.currentTimeMillis()
        if (now - (lastFired[event] ?: 0L) < 60_000) return
        lastFired[event] = now
        val key = TriggerMatch.routineKeyFor(event, AppContainer.assistant.executor.memory.routines().keys) ?: return
        Log.i(TAG, "olay rutini: ${event.name}")
        main.post { AppContainer.engine.runAutomatic("⚡ ${event.label}", key) }
    }

    private fun announceMessage(m: NotificationReader.Message) {
        val s = AppContainer.settings
        if (!inCar || !s.drivingMode || !s.driveAnnounce) return
        val engine = AppContainer.engine
        if (engine.isBusy) return
        engine.offer("${m.sender} ${m.appLabel}'tan mesaj gönderdi. Okuyayım mı?") {
            ToolResult(true, "${m.sender} diyor ki: ${m.text}")
        }
    }

    private val HEADSET_TYPES = setOf(
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
    )
}
