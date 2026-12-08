package com.furkan.asistan.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.VibrationEffect
import android.os.VibratorManager
import android.util.Log
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * "Seni dinliyorum" işareti: kısa, yumuşak, yükselen iki notalı ses + hafif titreşim (sessiz modda da hissedilir).
 * Siri'nin "hıhı"sı gibi: kullanıcı ne zaman konuşmaya başlayabileceğini anlar.
 */
class Earcon(private val context: Context) {

    private val pcm: ShortArray by lazy { buildChirp() }

    fun listening() {
        runCatching { playTone() }.onFailure { Log.w(TAG, "işaret sesi çalınamadı", it) }
        runCatching {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
                ?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
        }
    }

    private fun playTone() {
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
        track.write(pcm, 0, pcm.size)
        track.setNotificationMarkerPosition(pcm.size)
        track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
            override fun onMarkerReached(t: AudioTrack) { runCatching { t.release() } }
            override fun onPeriodicNotification(t: AudioTrack) {}
        })
        track.play()
    }

    /** 660 Hz → 990 Hz, her biri ~70 ms, yumuşak giriş/çıkış */
    private fun buildChirp(): ShortArray {
        val notes = listOf(660.0 to 0.07, 990.0 to 0.09)
        val out = ArrayList<Short>()
        for ((freq, sec) in notes) {
            val n = (RATE * sec).toInt()
            val fade = (RATE * 0.012).toInt()
            for (i in 0 until n) {
                val env = min(1.0, min(i.toDouble() / fade, (n - i).toDouble() / fade))
                val v = sin(2 * PI * freq * i / RATE) * env * VOLUME
                out += (v * Short.MAX_VALUE).toInt().toShort()
            }
        }
        return out.toShortArray()
    }

    companion object {
        private const val TAG = "Asistan"
        private const val RATE = 22050
        private const val VOLUME = 0.35
    }
}
