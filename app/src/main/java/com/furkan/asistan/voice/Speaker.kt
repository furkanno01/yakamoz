package com.furkan.asistan.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale
import java.util.UUID

/** Android TextToSpeech, Türkçe. Motor ayarlardan seçilebilir (TECHNOLOGY_DECISIONS §5). */
class Speaker(context: Context, engineSetting: String?) {

    // Ayar biçimi: null | "paket" | "paket|sesAdı" | "gemini:SesAdı"
    private val gemini: GeminiVoice? = engineSetting?.takeIf { it.startsWith("gemini:") }?.let {
        GeminiVoice({ runCatching { com.furkan.asistan.AppContainer.settings.apiKey }.getOrNull() }, it.removePrefix("gemini:"))
    }
    private val enginePackage: String? = if (gemini != null) null else engineSetting?.substringBefore('|')
    private val voiceName: String? = engineSetting?.takeIf { gemini == null && it.contains('|') }?.substringAfter('|')


    private val main = Handler(Looper.getMainLooper())
    @Volatile private var ready = false
    /** P1-16: motor başlatılamadıysa konuşma istekleri beklemeden "bitti" sayılır (oturum takılmasın) */
    @Volatile private var failed = false
    private val pending = mutableListOf<Pair<String, () -> Unit>>()
    private val callbacks = mutableMapOf<String, () -> Unit>()
    @Volatile private var started: String? = null
    var lastError: String? = null
        private set

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext, { status ->
        if (status == TextToSpeech.SUCCESS) {
            val r = engine().setLanguage(Locale.forLanguageTag("tr-TR"))
            voiceName?.let { vn -> runCatching { engine().voices?.firstOrNull { it.name == vn }?.let { v -> engine().voice = v } } }
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                lastError = "Seçili ses motorunda Türkçe yok."
                Log.w(TAG, lastError!!)
            }
            ready = true
            pending.toList().forEach { (t, cb) -> systemSpeak(t, cb) }
            pending.clear()
        } else {
            lastError = "Ses motoru başlatılamadı."
            Log.w(TAG, lastError!!)
            failed = true
            pending.forEach { it.second() }
            pending.clear()
        }
    }, enginePackage)

    private fun engine() = tts

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) { started = utteranceId }
            override fun onDone(utteranceId: String?) = finish(utteranceId)
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finish(utteranceId)
            override fun onError(utteranceId: String?, errorCode: Int) = finish(utteranceId)
            override fun onStop(utteranceId: String?, interrupted: Boolean) = finish(utteranceId)
        })
    }

    private fun finish(id: String?) {
        val cb = synchronized(callbacks) { callbacks.remove(id) } ?: return
        main.post(cb)
    }

    /** Metni okur, bitince onDone ana thread'de çağrılır. */
    fun speak(raw: String, onDone: () -> Unit = {}) {
        // Emoji, yıldız, bağlantı gibi işaretler okunmaz; %, °, TL sözcüğe çevrilir (ekrandaki metin değişmez)
        val text = com.furkan.asistan.nlu.SpeechText.clean(raw)
        if (text.isBlank()) { main.post(onDone); return }
        if (gemini != null) {
            gemini.remainder = null
            gemini.speak(text) { ok ->
                main.post {
                    if (ok) onDone()
                    else systemSpeak(gemini.remainder ?: text, onDone) // yarıda kaldıysa sadece kalanı oku
                }
            }
            return
        }
        systemSpeak(text, onDone)
    }

    private fun systemSpeak(text: String, onDone: () -> Unit) {
        if (failed) { main.post(onDone); return }
        if (!ready) { pending += text to onDone; return }
        val id = UUID.randomUUID().toString()
        synchronized(callbacks) { callbacks[id] = onDone }
        val r = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        // Motor sesi hiç başlatamadıysa (ses paketi inmemiş, motor takılmış) 30+ sn bekleme; cevap zaten ekranda
        main.postDelayed({
            if (started != id && synchronized(callbacks) { id in callbacks }) { Log.w(TAG, "ses motoru başlamadı, geçiliyor"); tts.stop(); finish(id) }
        }, 7_000)
        if (r != TextToSpeech.SUCCESS) finish(id)
    }

    fun stop() {
        gemini?.stop()
        tts.stop()
        // Motor hazır olmadan durdurulduysa bekleyen cümle sonradan okunmasın
        val waiting = pending.map { it.second }.also { pending.clear() }
        val all = synchronized(callbacks) { callbacks.values.toList().also { callbacks.clear() } }
        (all + waiting).forEach { main.post(it) }
    }

    /** "Sesi dene": Gemini sesi beklemedeyse hemen yeniden denensin */
    fun retryNow() { gemini?.resetCooldown() }

    fun shutdown() {
        gemini?.shutdown()
        // P1-16: bekleyen "bitti" geri çağrıları kaybolmasın (konuşma sırasında ses değiştirilirse oturum takılıyordu)
        val all = synchronized(callbacks) { callbacks.values.toList().also { callbacks.clear() } }
        val waiting = pending.map { it.second }.also { pending.clear() }
        (all + waiting).forEach { main.post(it) }
        runCatching { tts.shutdown() }
    }

    companion object {
        const val TAG = "Asistan"
        val ENGINES = listOf(
            null to "Sistem varsayılanı",
            "com.samsung.SMT" to "Samsung TTS",
            "com.google.android.tts" to "Google TTS",
        )

        /**
         * Seçilebilir tüm Türkçe sesler: her motorun Türkçe sesleri ("paket|ses") + Gemini sesleri ("gemini:Ses").
         * Motorlar tek tek açılıp kapatılır; sonuç ana thread'de döner.
         */
        fun loadTurkishVoices(context: Context, onResult: (List<Pair<String?, String>>) -> Unit) {
            val main = Handler(Looper.getMainLooper())
            val geminiVoices: List<Pair<String?, String>> =
                GeminiVoice.VOICES.map { (v, d) -> "gemini:$v" to "Gemini · $v ($d) — en doğal, internet gerekir" }
            val engines = installedEngines(context).mapNotNull { (pkg, label) -> pkg?.let { it to label.substringBefore(" (") } }
            Log.i(TAG, "ses motorları: ${engines.map { it.first }}")
            val out = mutableListOf<Pair<String?, String>>()
            // Gemini sesleri hemen görünsün; motor sesleri geldikçe eklenir
            main.post { onResult(geminiVoices) }
            fun next(i: Int) {
                if (i >= engines.size) { main.post { onResult(out.toList() + geminiVoices) }; return }
                val (pkg, label) = engines[i]
                var t: TextToSpeech? = null
                var finished = false
                fun done() {
                    if (finished) return
                    finished = true
                    runCatching { t?.shutdown() }
                    main.post { onResult(out.toList() + geminiVoices) }
                    next(i + 1)
                }
                // Bazı motorlar (model yükleyenler) geç cevap verir: 4 sn'de vazgeç
                main.postDelayed({ if (!finished) { Log.w(TAG, "ses motoru cevap vermedi: $pkg"); done() } }, 4000)
                t = TextToSpeech(context.applicationContext, { st ->
                    main.post {
                        if (finished) return@post
                        if (st == TextToSpeech.SUCCESS) runCatching {
                            val tr = t!!.voices.orEmpty().filter { it.locale.language == "tr" }.sortedBy { it.name }
                            Log.i(TAG, "$pkg Türkçe ses sayısı: ${tr.size}")
                            tr.forEachIndexed { n, v ->
                                val net = if (v.isNetworkConnectionRequired) "internetli" else "internetsiz"
                                out += "$pkg|${v.name}" to "$label · ses ${n + 1} ($net)"
                            }
                        }.onFailure { Log.w(TAG, "$pkg sesleri okunamadı", it) }
                        else Log.w(TAG, "$pkg başlatılamadı: $st")
                        done()
                    }
                }, pkg)
            }
            main.post { next(0) }
        }

        /** Telefonda yüklü tüm ses motorları (Samsung, Google, SherpaTTS/Piper …). */
        fun installedEngines(context: Context): List<Pair<String?, String>> {
            val pm = context.packageManager
            val found = runCatching {
                pm.queryIntentServices(android.content.Intent("android.intent.action.TTS_SERVICE"), 0)
                    .map { it.serviceInfo.packageName to it.loadLabel(pm).toString() }
                    .distinctBy { it.first }
            }.getOrDefault(emptyList())
            return listOf<Pair<String?, String>>(null to "Sistem varsayılanı") +
                found.sortedBy { it.second }.map { (pkg, label) ->
                    pkg to (if (pkg.contains("ttsengine") || pkg.contains("sherpa")) "$label (Piper, internetsiz)" else label)
                }
        }
    }
}
