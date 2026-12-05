package com.furkan.asistan.wakeword

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import kotlin.math.sqrt

/**
 * Düşük güçlü uyandırma kelimesi dinleyicisi (ARCHITECTURE §6.3):
 *  - Mikrofon sürekli okunur ama Vosk yalnızca ses enerjisi eşiği aşınca beslenir (basit VAD kapısı).
 *  - Vosk kısıtlı gramer modunda: sadece uyandırma ifadesini veya [unk] tanır.
 *  - Ham ses hiçbir yere yazılmaz.
 */
class WakeWordDetector(
    private val modelPath: String,
    private val phrase: String,
    private val onDetected: () -> Unit,
) {
    /** Algılama için ifadenin en uzun kelimesi yeterli ("hey asistan" → "asistan") */
    private val keyWord: String = phrase.split(' ').filter { it.isNotBlank() }.maxByOrNull { it.length } ?: phrase

    @Volatile private var running = false
    @Volatile private var paused = false
    private var thread: Thread? = null

    /** Ölçüm için: Vosk'a kaç ms ses verildi (pil tahmini) */
    @Volatile var voskFedMs = 0L; private set
    @Volatile var detections = 0; private set

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "WakeWord").apply { priority = Thread.NORM_PRIORITY - 1; start() }
    }

    fun stop() {
        running = false
        thread?.join(1500)
        thread = null
    }

    /** Konuşma oturumu mikrofonu kullanırken kayıt tamamen bırakılır. */
    fun setPaused(p: Boolean) { paused = p }

    @SuppressLint("MissingPermission")
    private fun loop() {
        LibVosk.setLogLevel(LogLevel.WARNINGS)
        val model = try { Model(modelPath) } catch (e: Exception) {
            Log.e(TAG, "Vosk modeli yüklenemedi", e); running = false; return
        }
        // "hey" gibi kelimeler Türkçe sözlükte olmayabilir; ifadeyi, tek tek kelimelerini ve [unk]'u veriyoruz.
        val words = phrase.split(' ').filter { it.isNotBlank() }
        val grammar = JSONArray().apply { put(phrase); words.forEach { put(it) }; put("[unk]") }.toString()
        Log.i(TAG, "wake grammar=$grammar anahtar='$keyWord'")
        val recognizer = Recognizer(model, SAMPLE_RATE.toFloat(), grammar)

        val chunk = SAMPLE_RATE / 10 // 100 ms
        val buf = ShortArray(chunk)
        val preRoll = ArrayDeque<ShortArray>() // eşikten önceki 300 ms
        var record: AudioRecord? = null
        var noiseFloor = 300.0
        var hangover = 0
        var feeding = false

        try {
            while (running) {
                if (paused) {
                    record?.let { runCatching { it.stop() }; it.release() }
                    record = null
                    feeding = false; preRoll.clear(); recognizer.reset()
                    Thread.sleep(200)
                    continue
                }
                if (record == null) {
                    val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                    record = AudioRecord(
                        MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, chunk * 4)
                    )
                    if (record.state != AudioRecord.STATE_INITIALIZED) {
                        Log.w(TAG, "AudioRecord başlatılamadı, 2 sn sonra tekrar")
                        record.release(); record = null; Thread.sleep(2000); continue
                    }
                    record.startRecording()
                }
                val n = record.read(buf, 0, chunk)
                if (n <= 0) continue

                val rms = rms(buf, n)
                val speech = rms > maxOf(200.0, noiseFloor * 2.0)
                if (!speech && !feeding) noiseFloor = noiseFloor * 0.95 + rms * 0.05

                if (speech) {
                    if (!feeding) {
                        feeding = true
                        preRoll.forEach { recognizer.acceptWaveForm(it, it.size); voskFedMs += 100 }
                        preRoll.clear()
                    }
                    hangover = 8 // konuşma bittikten sonra 800 ms daha besle
                } else if (!feeding) {
                    preRoll.addLast(buf.copyOf(n)); if (preRoll.size > 3) preRoll.removeFirst()
                    continue
                }

                voskFedMs += 100
                val isFinal = recognizer.acceptWaveForm(buf, n)
                if (isFinal && check(recognizer.result)) continue
                if (!speech && --hangover <= 0) {
                    feeding = false
                    check(recognizer.finalResult)
                    recognizer.reset()
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Wake word döngüsü hatası", e)
        } finally {
            record?.let { runCatching { it.stop() }; it.release() }
            recognizer.close()
            model.close()
        }
    }

    /** true dönerse algılandı */
    private fun check(json: String): Boolean {
        val text = runCatching { JSONObject(json).optString("text") }.getOrDefault("")
        if (text.isBlank()) return false
        Log.d(TAG, "wake aday: '$text'")
        if (text.split(' ').contains(keyWord)) {
            detections++
            Log.i(TAG, "UYANDIRMA KELİMESİ algılandı: '$text'")
            paused = true // oturum başlayınca servis de duraklatır; mikrofonu hemen bırak
            onDetected()
            return true
        }
        return false
    }

    private fun rms(b: ShortArray, n: Int): Double {
        var sum = 0.0
        for (i in 0 until n) { val v = b[i].toDouble(); sum += v * v }
        return sqrt(sum / n)
    }

    companion object {
        const val TAG = "Asistan"
        const val SAMPLE_RATE = 16000
    }
}
