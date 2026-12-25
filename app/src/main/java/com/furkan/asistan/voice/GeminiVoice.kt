package com.furkan.asistan.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Gemini TTS: aynı Gemini API anahtarıyla doğal Türkçe ses (internet gerekir).
 * Yanıt ham PCM (16 bit, mono, 24 kHz). Hata olursa çağıran sistem sesine düşer.
 */
class GeminiVoice(private val apiKey: () -> String?, private val voice: String) {

    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "GeminiVoice").apply { isDaemon = true } }
    private val generation = AtomicInteger(0)
    @Volatile private var track: AudioTrack? = null
    private val cache = object : LinkedHashMap<String, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, ByteArray>?) = size > 20
    }

    /** onDone(true) = okundu; onDone(false) = başarısız, sistem sesine düş. Arka plan thread'inden çağrılır. */
    /** Ses üretimi ayrı iş parçacığında: 1. parça çalarken 2. parça üretilir (gecikme ≈ sadece ilk parça). */
    private val synthPool = Executors.newSingleThreadExecutor { r -> Thread(r, "GeminiVoiceSynth").apply { isDaemon = true } }

    private fun cachedSynth(part: String): ByteArray? =
        synchronized(cache) { cache[part] } ?: synth(part)?.also { if (part.length < 60) synchronized(cache) { cache[part] = it } }

    fun speak(text: String, onDone: (Boolean) -> Unit) {
        val gen = generation.incrementAndGet()
        val parts = splitForSpeech(text)
        // Hepsini sıraya koy: üretim sırayla, çalma sırayla; ikisi üst üste biner
        val futures = parts.map { part -> synthPool.submit<ByteArray?> { if (gen != generation.get()) null else cachedSynth(part) } }
        io.execute {
            var playedAny = false
            for ((i, f) in futures.withIndex()) {
                if (gen != generation.get()) { futures.forEach { it.cancel(true) }; onDone(true); return@execute }
                val pcm = runCatching { f.get(if (playedAny) 15L else TOTAL_MS / 1000 + 1, java.util.concurrent.TimeUnit.SECONDS) }.getOrNull()
                // Beklerken durdurulduysa sistem sesine düşme (susturulan cümle yeniden okunuyordu)
                if (gen != generation.get()) { futures.forEach { it.cancel(true) }; onDone(true); return@execute }
                if (pcm == null) {
                    futures.forEach { it.cancel(true) }
                    // Hiç okunamadıysa sistem sesine düş; yarıda kaldıysa kalanını sistem okusun diye false
                    Log.w(TAG, "Gemini ses parçası ${i + 1}/${parts.size} üretilemedi")
                    if (!playedAny) { onDone(false); return@execute }
                    remainder = parts.drop(i).joinToString(" ")
                    onDone(false); return@execute
                }
                play(pcm, gen)
                playedAny = true
            }
            onDone(true)
        }
    }

    /** Yarıda kalınca sistem sesinin okuyacağı kalan metin (Speaker okur). */
    @Volatile var remainder: String? = null

    fun stop() {
        generation.incrementAndGet()
        runCatching { track?.pause(); track?.flush() }
    }

    fun shutdown() { stop(); io.shutdownNow(); synthPool.shutdownNow(); runCatching { track?.release() } }

    private fun synth(text: String): ByteArray? {
        if (System.currentTimeMillis() < cooldownUntil) return null
        val key = apiKey() ?: return null
        val deadline = System.currentTimeMillis() + TOTAL_MS
        val models = listOfNotNull(workingModel) + MODELS
        for (m in models.distinct()) {
            val t0 = System.currentTimeMillis()
            if (deadline - t0 < 1_500) break
            val r = runCatching { request(key, m, text, (deadline - t0).toInt()) }
            r.getOrNull()?.let {
                workingModel = m
                Log.i(TAG, "Gemini ses $m/$voice ${System.currentTimeMillis() - t0} ms, ${it.size / 48} ms ses")
                return it
            }
            Log.w(TAG, "Gemini ses $m başarısız: ${r.exceptionOrNull()?.message}")
        }
        // Kota dolmuş ya da internet zayıf: birkaç dakika boyunca her cümlede yeniden bekletme, telefon sesi okusun
        if (!Thread.currentThread().isInterrupted) cooldownUntil = System.currentTimeMillis() + COOLDOWN_MS
        return null
    }

    @Volatile private var cooldownUntil = 0L
    fun resetCooldown() { cooldownUntil = 0L }

    private fun request(key: String, model: String, text: String, timeoutMs: Int): ByteArray {
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(
                JSONObject().put("text", text)))))
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject().put("voiceConfig", JSONObject().put("prebuiltVoiceConfig",
                    JSONObject().put("voiceName", voice)))))
        val r = com.furkan.asistan.gemini.Http.postJson(
            "${com.furkan.asistan.gemini.GeminiClient.ORIGIN}/v1beta/models/$model:generateContent",
            mapOf("x-goog-api-key" to key), body.toString(), 4_000, timeoutMs)
        if (r.code != 200) throw IllegalStateException("HTTP ${r.code}")
        val data = JSONObject(r.body).getJSONArray("candidates").getJSONObject(0).getJSONObject("content")
            .getJSONArray("parts").getJSONObject(0).getJSONObject("inlineData").getString("data")
        return trimSilenceAndNoise(Base64.decode(data, Base64.DEFAULT))
    }

    /**
     * Baş ve sondaki sessizlik/cızırtıyı keser, sona kısa bir sönümleme ekler.
     * Konuşma = pencere enerjisi, en yüksek pencere enerjisinin %12'sinden fazla olan 20 ms'lik bölümler.
     */
    private fun trimSilenceAndNoise(pcm: ByteArray): ByteArray {
        val n = pcm.size / 2
        if (n < 4800) return pcm
        val s = ShortArray(n) { i -> ((pcm[2 * i + 1].toInt() shl 8) or (pcm[2 * i].toInt() and 0xff)).toShort() }
        val win = 480 // 20 ms @ 24 kHz
        val rms = DoubleArray(n / win) { w ->
            var acc = 0.0
            for (i in w * win until (w + 1) * win) { val v = s[i].toDouble(); acc += v * v }
            Math.sqrt(acc / win)
        }
        val peak = rms.maxOrNull() ?: return pcm
        val thr = peak * 0.12
        // Sıfır geçiş oranı: cızırtı/parazit yüksek (>0.3), konuşmadaki ünlüler düşük
        val zcr = DoubleArray(rms.size) { w ->
            var z = 0
            for (i in w * win + 1 until (w + 1) * win) if ((s[i] >= 0) != (s[i - 1] >= 0)) z++
            z.toDouble() / win
        }
        val first = rms.indexOfFirst { it > thr }.coerceAtLeast(0)
        var last = rms.indexOfLast { it > thr }.coerceAtLeast(first)
        // Sondaki gürültü patlamasını kes: sondan geriye, cızırtı benzeri (yüksek ZCR) veya sessiz pencereleri at (en fazla 1,5 sn)
        val tailInfo = (maxOf(0, last - 6)..last).joinToString(" ") { "%.2f/%.2f".format(rms[it] / peak, zcr[it]) }
        var cut = 0
        // Model bazen konuşmadan sonra kısa bir dijital sessizlik + "cızt" patlaması ekliyor:
        // son 400 ms içinde tam sessiz (≈0) bir pencere varsa, sonrasını at.
        val tailStart = maxOf(first, rms.size - 20)
        val silentIdx = (rms.size - 1 downTo tailStart).firstOrNull { rms[it] < peak * 0.005 }
        if (silentIdx != null && silentIdx > first) {
            // sessizliğin başına kadar geri git
            var k = silentIdx
            while (k > first && rms[k - 1] < peak * 0.005) k--
            cut = rms.size - k
            last = k - 1
        }
        while (last > first && cut < 75 && (zcr[last] > 0.30 || rms[last] < thr)) { last--; cut++ }
        Log.i(TAG, "Gemini ses son pencereler (enerji/zcr): $tailInfo · gürültü olarak kesilen: ${cut * 20} ms")
        val start = maxOf(0, (first - 5) * win)              // 100 ms önce
        val end = minOf(n, (last + 1 + (if (cut > 0) 2 else 10)) * win) // konuşmadan sonra 40-200 ms
        val fade = minOf(1200, end - start)                  // 50 ms sönümleme
        val out = ByteArray((end - start) * 2)
        for (i in start until end) {
            var v = s[i].toInt()
            val fromEnd = end - i
            if (fromEnd < fade) v = v * fromEnd / fade
            out[2 * (i - start)] = (v and 0xff).toByte()
            out[2 * (i - start) + 1] = ((v shr 8) and 0xff).toByte()
        }
        Log.i(TAG, "Gemini ses kırpma: ${n / 24} ms → ${(end - start) / 24} ms (baş ${start / 24} ms, son ${(n - end) / 24} ms kesildi)")
        return out
    }

    private fun play(raw: ByteArray, gen: Int) {
        val pcm = raw + ByteArray(4800) // 100 ms sessizlik: durdururken tık/cızırtı olmasın
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(24000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT) * 4)
            .build()
        track = t
        try {
            t.play()
            var off = 0
            while (off < pcm.size && gen == generation.get()) {
                val n = t.write(pcm, off, minOf(8192, pcm.size - off))
                if (n <= 0) break
                off += n
            }
            // Tamponda kalan sesin bitmesini bekle
            val totalFrames = pcm.size / 2
            val end = System.currentTimeMillis() + 3000
            while (gen == generation.get() && t.playbackHeadPosition < totalFrames && System.currentTimeMillis() < end) Thread.sleep(30)
        } finally {
            runCatching { t.stop() }; t.release(); if (track === t) track = null
        }
    }

    companion object {
        private const val TAG = "Asistan"
        /** İlk ses en çok bu kadar beklenir; sonra telefonun kendi sesi okur */
        private const val TOTAL_MS = 9_000L
        private const val COOLDOWN_MS = 3 * 60_000L

        /**
         * Metni okunacak parçalara böler: cümle sonlarından; çok kısa cümleler birleştirilir (≥40 karakter),
         * ilk parça kısa tutulur ki ilk ses çabuk gelsin. Saf fonksiyon (birim testli).
         */
        fun splitForSpeech(text: String, firstMax: Int = 140, max: Int = 260): List<String> {
            val sentences = Regex("(?<=[.!?…])\\s+").split(text.trim()).map { it.trim() }.filter { it.isNotEmpty() }
            if (sentences.isEmpty()) return emptyList()
            val out = mutableListOf<String>()
            var cur = StringBuilder()
            for (snt in sentences) {
                val limit = if (out.isEmpty()) firstMax else max
                if (cur.isNotEmpty() && (cur.length >= 40 || cur.length + snt.length + 1 > limit)) { out += cur.toString(); cur = StringBuilder() }
                if (cur.isNotEmpty()) cur.append(' ')
                cur.append(snt)
            }
            if (cur.isNotEmpty()) out += cur.toString()
            return out
        }
        @Volatile private var workingModel: String? = null
        val MODELS = listOf("gemini-3.8-flash-lite-tts", "gemini-3.8-flash-tts", "gemini-3.1-flash-tts-preview", "gemini-2.5-flash-preview-tts")

        /** Gemini hazır sesleri (isim → açıklama) */
        val VOICES = listOf(
            "Kore" to "kadın, net", "Aoede" to "kadın, ferah", "Leda" to "kadın, genç", "Zephyr" to "kadın, parlak",
            "Charon" to "erkek, bilgilendirici", "Puck" to "erkek, neşeli", "Fenrir" to "erkek, heyecanlı", "Orus" to "erkek, tok",
        )
    }
}
