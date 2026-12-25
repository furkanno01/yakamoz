package com.furkan.asistan

import android.content.Context
import com.furkan.asistan.conversation.ConversationEngine
import com.furkan.asistan.settings.AppSettings

/** Manuel bağımlılık konteyneri (TECHNOLOGY_DECISIONS §7). Ekran ve servis aynı nesneleri paylaşır. */
object AppContainer {
    @Volatile private var initialized = false
    lateinit var settings: AppSettings; private set
    lateinit var assistant: Assistant; private set
    lateinit var engine: ConversationEngine; private set

    /** Şu an bir konuşma sürüyor mu (uygulama hiç başlamadıysa false) */
    val busy: Boolean get() = initialized && engine.isBusy

    /** Ana thread'den çağrılmalı (ConversationEngine ses bileşenleri ana thread ister). */
    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val app = context.applicationContext
            com.furkan.asistan.support.Diagnostics.install(app)
            settings = AppSettings(app)
            assistant = Assistant(app, settings)
            engine = ConversationEngine(app, settings, assistant)
            initialized = true
            // Olay rutinleri ve sürüş modu (kulaklık, şarj, araba)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                runCatching { com.furkan.asistan.context.ContextTriggers.start(app) }
                    .onFailure { android.util.Log.w("Asistan", "bağlam tetikleyicileri başlamadı", it) }
                runCatching { com.furkan.asistan.ui.FloatingOrb(app, engine, settings).start() }
                    .onFailure { android.util.Log.w("Asistan", "konuşma balonu başlamadı", it) }
            }
        }
    }
}
