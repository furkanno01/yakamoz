package com.furkan.asistan.launch

import android.content.Intent

/**
 * Asistanı tuş/kısayol ile başlatma yolları:
 * - ASSIST: Samsung yan tuşu basılı tutma (varsayılan dijital asistan seçiliyse)
 * - VOICE_COMMAND: kulaklık tuşunu basılı tutma
 * - LISTEN / TOGGLE_WAKE / ENABLE_WAKE: simge kısayolları ve hızlı ayarlar düğmesi
 * Intent'ten veri (extra) okunmaz; yalnızca eylem adına bakılır (SECURITY: dışarıdan yük işlenmez).
 */
object LaunchActions {
    const val LISTEN = "com.furkan.asistan.LISTEN"
    const val TOGGLE_WAKE = "com.furkan.asistan.TOGGLE_WAKE"
    const val ENABLE_WAKE = "com.furkan.asistan.ENABLE_WAKE"

    /** Alarm listesini aç (durum çubuğundaki alarm simgesi) */
    const val ALARMS = "com.furkan.asistan.ALARMS"

    enum class Kind { ALARMS, LISTEN, TOGGLE_WAKE, ENABLE_WAKE, NORMAL_OPEN, NONE }

    /** Saf fonksiyon (birim testli). */
    fun classify(action: String?, isFreshLaunch: Boolean): Kind = when (action) {
        Intent.ACTION_ASSIST, Intent.ACTION_VOICE_COMMAND, "android.intent.action.VOICE_ASSIST", LISTEN -> Kind.LISTEN
        ALARMS -> Kind.ALARMS
        TOGGLE_WAKE -> Kind.TOGGLE_WAKE
        ENABLE_WAKE -> Kind.ENABLE_WAKE
        Intent.ACTION_MAIN -> if (isFreshLaunch) Kind.NORMAL_OPEN else Kind.NONE
        else -> Kind.NONE
    }
}
