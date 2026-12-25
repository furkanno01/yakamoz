package com.furkan.asistan.conversation

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.util.Log

/**
 * Konuşurken müziğin sesini kısar, iş bitince geri açar. Müzik DURDURULMAZ ("sonraki şarkı", "durdur" anlamlı kalsın).
 * Ana thread'den kullanılır.
 */
class AudioFocus(context: Context) {
    private val am = context.getSystemService(AudioManager::class.java)
    private var held = false
    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        // Başka uygulama odağı alırsa (Spotify çalmaya başladı) bir sonraki konuşmada yeniden istenir
        .setOnAudioFocusChangeListener { if (it < 0) held = false }
        .build()

    fun request() {
        if (held) return
        held = runCatching { am.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED }
            .onFailure { Log.w("Asistan", "ses odağı alınamadı", it) }.getOrDefault(false)
    }

    fun release() {
        held = false
        runCatching { am.abandonAudioFocusRequest(request) }
    }
}
