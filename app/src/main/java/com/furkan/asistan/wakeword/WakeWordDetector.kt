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

    /** Beklemeden döner: döngü en geç ~100 ms içinde mikrofonu bırakıp kendini kapatır (ana thread takılmasın). */
    fun stop() {
        running = false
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
        val recognizer = try { createRecognizer(model) } catch (e: Exception) {
            Log.e(TAG, "Vosk tanıyıcısı kurulamadı", e); running = false; model.close(); return
        }
        try {
            // Beklenmeyen bir ses hatası dinlemeyi kalıcı susturmasın: kaydı kapat, biraz bekle, yeniden dene
            while (running) {
                runCatching { listen(recognizer) }.onFailure {
                    Log.e(TAG, "Wake word döngüsü hatası, yeniden denenecek", it)
                    runCatching { Thread.sleep(2000) }
                }
            }
        } finally {
            recognizer.close()
            model.close()
        }
    }

    /** Anahtar kelime Vosk'un Türkçe sözlüğünde yok: serbest tanıma + yazım yakınlığı ile aranır */
    internal var fuzzy = false
        private set

    internal fun createRecognizer(model: Model): Recognizer {
        val words = phrase.split(' ').filter { it.isNotBlank() }
        val known = words.filter { inVocabulary(model, it) != false }
        fuzzy = keyWord !in known
        if (fuzzy) {
            Log.w(TAG, "wake: '$keyWord' Vosk sözlüğünde yok; yakın ses eşleşmesi kullanılacak")
            return Recognizer(model, SAMPLE_RATE.toFloat())
        }
        // İfadeyi (bütün kelimeleri biliniyorsa), tek tek kelimelerini ve [unk]'u veriyoruz
        val grammar = JSONArray().apply { if (known.size == words.size) put(phrase); known.forEach { put(it) }
            // Benzer sesli yaygın kelimeler de seçenek olunca "yapacağız" zorla "yakamoz"a benzetilmez
            DECOYS.filter { it != keyWord && it !in known && inVocabulary(model, it) != false }.forEach { put(it) }
            put("[unk]") }.toString()
        Log.i(TAG, "wake grammar=${grammar.length} karakter, anahtar='$keyWord' sözlükte olmayan=${words - known.toSet()}")
        return Recognizer(model, SAMPLE_RATE.toFloat(), grammar).apply { setWords(true) }
    }

    /** null = sorulamadı */
    internal fun inVocabulary(model: Model, word: String): Boolean? = runCatching {
        com.sun.jna.NativeLibrary.getInstance("vosk").getFunction("vosk_model_find_word").invokeInt(arrayOf<Any>(model.pointer, word)) >= 0
    }.onFailure { Log.w(TAG, "sözlük sorgulanamadı: ${it.message}") }.getOrNull()

    @SuppressLint("MissingPermission")
    private fun listen(recognizer: Recognizer) {
        val chunk = SAMPLE_RATE / 10 // 100 ms
        val buf = ShortArray(chunk)
        val preRoll = ArrayDeque<ShortArray>() // eşikten önceki 300 ms
        var record: AudioRecord? = null
        var noiseFloor = 300.0
        var hangover = 0
        var feeding = false

        fun closeRecord() { record?.let { runCatching { it.stop() }; it.release() }; record = null }

        try {
            while (running) {
                if (paused) {
                    closeRecord()
                    feeding = false; partialHits = 0; preRoll.clear(); recognizer.reset()
                    Thread.sleep(150)
                    continue
                }
                val rec = record ?: run {
                    val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                    val r = AudioRecord(
                        MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, chunk * 4)
                    )
                    if (r.state != AudioRecord.STATE_INITIALIZED) {
                        Log.w(TAG, "AudioRecord başlatılamadı, 1 sn sonra tekrar")
                        r.release(); null
                    } else { r.startRecording(); record = r; r }
                }
                if (rec == null) { Thread.sleep(1000); continue }
                val n = rec.read(buf, 0, chunk)
                if (n < 0) {
                    // Mikrofon elimizden alındı (arama, başka uygulama): boş dönüp işlemciyi yakmak yerine yeniden aç
                    Log.w(TAG, "mikrofon okunamadı ($n), yeniden açılıyor")
                    closeRecord(); Thread.sleep(500); continue
                }
                if (n == 0) { Thread.sleep(20); continue }

                val rms = rms(buf, n)
                val speech = rms > maxOf(200.0, noiseFloor * 2.0)
                if (!speech && !feeding) noiseFloor = noiseFloor * 0.95 + rms * 0.05

                if (speech) {
                    if (!feeding) {
                        feeding = true; partialHits = 0
                        preRoll.forEach { recognizer.acceptWaveForm(it, it.size); voskFedMs += 100 }
                        preRoll.clear()
                    }
                    hangover = 8 // konuşma bittikten sonra 800 ms daha besle
                } else if (!feeding) {
                    preRoll.addLast(buf.copyOf(n)); if (preRoll.size > 3) preRoll.removeFirst()
                    continue
                }

                voskFedMs += 100
                if (recognizer.acceptWaveForm(buf, n)) {
                    partialHits = 0
                    if (check(recognizer.result)) continue
                } else {
                    if (onPartial(textOf(recognizer.partialResult, "partial"))) { detected("kısmi"); continue }
                }
                if (!speech && --hangover <= 0) {
                    feeding = false; partialHits = 0
                    check(recognizer.finalResult)
                    recognizer.reset()
                }
            }
        } finally { closeRecord() }
    }

    private fun textOf(json: String, key: String) = runCatching { JSONObject(json).optString(key) }.getOrDefault("")

    private var partialHits = 0

    /**
     * Hızlı yol: cümlenin bitmesini (0,8 sn sessizlik) beklemeden uyanır. Ara sonuçlar oynaktır ("yapamaz" bir an
     * "yakamoz" görünebilir), bu yüzden İFADENİN TAMAMI ("hey yakamoz") art arda 3 kez (300 ms) görülmeli.
     * Tek başına "yakamoz" demek de çalışır ama kesin sonuç beklenir.
     */
    internal fun onPartial(text: String): Boolean {
        partialHits = if (!fuzzy && phrase.contains(' ') && " $text ".contains(" $phrase ")) partialHits + 1 else 0
        return (partialHits >= 3).also { if (it) partialHits = 0 }
    }

    internal fun matches(text: String): Boolean {
        if (text.isBlank()) return false
        val words = text.split(' ')
        if (keyWord in words) return true
        if (!fuzzy) return false
        // "yaka moz" / "yakamos" gibi: komşu parçaları birleştirip en çok 1 harf farkla karşılaştır
        val joined = words + words.zipWithNext { a, b -> a + b } + (0..words.size - 3).map { words[it] + words[it + 1] + words[it + 2] }
        return joined.any { com.furkan.asistan.nlu.TurkishText.levenshtein(it, keyWord) <= 1 }
    }

    /**
     * Kesin sonuç uyandırsın mı? İfadenin tamamı yeterli; tek başına anahtar kelime ("yakamoz") için tanıyıcının
     * emin olması (güven ≥ 0,9) gerekir, çünkü gündelik konuşmada en çok onunla karışır.
     */
    internal fun accepts(json: String): Boolean {
        val text = textOf(json, "text")
        if (!matches(text)) return false
        if (fuzzy || " $text ".contains(" $phrase ")) return true
        val conf = runCatching {
            val a = JSONObject(json).getJSONArray("result")
            (0 until a.length()).map { a.getJSONObject(it) }.filter { it.getString("word") == keyWord }.maxOf { it.getDouble("conf") }
        }.getOrDefault(0.0)
        Log.i(TAG, "wake: yalnız anahtar kelime, güven=%.2f".format(conf))
        return conf >= 0.9
    }

    /** true dönerse algılandı */
    private fun check(json: String): Boolean {
        if (!accepts(json)) return false
        detected("tam"); return true
    }

    private fun detected(how: String) {
        detections++
        Log.i(TAG, "UYANDIRMA KELİMESİ algılandı ($how)")
        paused = true // oturum başlayınca servis de duraklatır; mikrofonu hemen bırak
        onDetected()
    }

    private fun rms(b: ShortArray, n: Int): Double {
        var sum = 0.0
        for (i in 0 until n) { val v = b[i].toDouble(); sum += v * v }
        return sqrt(sum / n)
    }

    companion object {
        /** Uyandırma kelimeleriyle karışabilen sık kelimeler (Vosk sözlüğünde olmayanlar kendiliğinden elenir) */
        private val DECOYS = ("yapamaz yapmaz yapacağız yapacağım yaparız yapalım yapar yaparsın yaptık yaptım yakalamaz yakala yakında yakın yakar yakamaz " +
            "yatmaz yalnız yanlış yavaş yarın yarım yazık yazmaz yaz yaşamaz yaramaz ya ne ama o mı mu hem her hep hey haydi hadi hele heyecan kalmaz kalmış kamış kaymaz " +
            "akşama akşam olmaz olamaz konuşmaz koymaz kaçmaz karamsar sakın az biz siz temmuz domuz omuz bakamaz çıkamaz ağız asla insan asıl nasıl " +
            "istasyon asistanlık arslan aslan destan bostan listeden merhaba").split(' ').distinct()
        const val TAG = "Asistan"
        const val SAMPLE_RATE = 16000
    }
}
