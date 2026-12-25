package com.furkan.asistan.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import java.util.concurrent.Executors

/**
 * Sistem konuşma tanıyıcısı (TECHNOLOGY_DECISIONS §2, S24 FE'de Speech Services by Google).
 * Tüm çağrılar ana thread'den yapılmalıdır.
 */
class SpeechInput(private val context: Context) {

    interface Listener {
        fun onReady()
        fun onPartial(text: String)
        fun onFinal(text: String)
        /** silence = kullanıcı bir şey söylemedi (oturumu kapatmak için) */
        fun onError(message: String, silence: Boolean)
        /** Mikrofon ses seviyesi (dB, yaklaşık -2..10) — arayüzdeki küre dalgası için */
        fun onLevel(db: Float) {}
    }

    private var recognizer: SpeechRecognizer? = null

    val isAvailable: Boolean get() = SpeechRecognizer.isRecognitionAvailable(context)

    private val audio = context.getSystemService(android.media.AudioManager::class.java)
    private var routedToHeadset = false

    /**
     * Bluetooth kulaklık bağlıysa dinlerken onun mikrofonunu kullan (yoksa Android telefon mikrofonunu seçer).
     * Kablolu/USB kulaklık mikrofonu sistem tarafından zaten seçilir.
     */
    private fun routeToHeadsetMic() {
        runCatching {
            val bt = audio.availableCommunicationDevices.firstOrNull {
                it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET
            } ?: return
            routedToHeadset = audio.setCommunicationDevice(bt)
            Log.i(TAG, "kulaklık mikrofonu: ${bt.productName} -> $routedToHeadset")
        }.onFailure { Log.w(TAG, "kulaklık mikrofonu seçilemedi", it) }
    }

    private fun releaseHeadsetMic() {
        if (routedToHeadset) runCatching { audio.clearCommunicationDevice() }
        routedToHeadset = false
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val earcon = Earcon(context)

    /**
     * Dinlemeye başla. Tanıyıcı turlar arasında yeniden kullanılır: her turda yok edip yenisini kurmak
     * Google servisinin bağlantıyı koparmasına (hata 11) yol açıyordu. Yine de bağlantı koparsa
     * tanıyıcı sıfırdan kurulup en çok iki kez tekrar denenir.
     */
    fun start(listener: Listener) {
        main.removeCallbacksAndMessages(null)
        val g = ++generation
        recognizer?.let { runCatching { it.cancel() } }
        routeToHeadsetMic()
        begin(listener, 0, g)
    }

    /** Her start/stop ile artar: iptal edilmiş turdan geç gelen geri çağrılar yok sayılır (yoksa mikrofon kendi kendine açılabiliyordu). */
    private var generation = 0

    private fun begin(listener: Listener, attempt: Int, g: Int) {
        if (g != generation) return
        var ready = false
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also { recognizer = it }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (g != generation) return
                ready = true
                earcon.listening() // "hıhı": artık konuşabilirsin
                listener.onReady()
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) { if (g == generation) listener.onLevel(rmsdB) }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onPartialResults(partialResults: Bundle?) {
                if (g != generation) return
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.let { listener.onPartial(it) }
            }

            override fun onResults(results: Bundle?) {
                if (g != generation) return
                releaseHeadsetMic()
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (text.isNullOrBlank()) listener.onError("Bir şey duyamadım.", silence = true)
                else listener.onFinal(text)
            }

            override fun onError(error: Int) {
                if (g != generation) return
                Log.i(TAG, "STT hata kodu $error" + if (attempt > 0) " ($attempt. yeniden denemeden sonra)" else "")
                // Servis bağlantısı koptu / tanıyıcı takıldı: sıfırdan kurup en çok iki kez daha dene
                if (attempt < 2 && (error in RETRYABLE || (!ready && error == SpeechRecognizer.ERROR_NO_MATCH))) {
                    recognizer?.let { runCatching { it.destroy() } }
                    recognizer = null
                    main.postDelayed({ begin(listener, attempt + 1, g) }, if (attempt == 0) 200L else 600L)
                    return
                }
                releaseHeadsetMic()
                val silence = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                val msg = when (error) {
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Ses tanıma için internet gerekiyor."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Mikrofon izni yok."
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Ses tanıyıcı meşgul."
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Türkçe ses tanıma kullanılamıyor."
                    else -> if (silence) "Bir şey duyamadım." else "Ses tanıma hatası ($error)."
                }
                listener.onError(msg, silence)
            }
        })
        r.startListening(recognizerIntent())
    }

    /** Dinlemeyi bırak; tanıyıcı bir sonraki tur için açık kalır. */
    fun stop() {
        generation++
        main.removeCallbacksAndMessages(null)
        releaseHeadsetMic()
        recognizer?.let { runCatching { it.cancel() } }
    }

    /** Tamamen kapat (uygulama/servis kapanırken). */
    fun release() {
        stop()
        recognizer?.let { runCatching { it.destroy() } }
        recognizer = null
    }

    /** Türkçe için cihaz üstü (internetsiz) tanıma destekleniyor mu? ARCHITECTURE §10 açık soru 1. */
    fun checkTurkishSupport(onResult: (String) -> Unit) {
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            onResult("Cihaz üstü (internetsiz) tanıma bu telefonda yok. Ses tanıma internetle çalışacak.")
            return
        }
        val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        r.checkRecognitionSupport(recognizerIntent(), Executors.newSingleThreadExecutor(), object : RecognitionSupportCallback {
            override fun onSupportResult(s: RecognitionSupport) {
                fun has(list: List<String>) = list.any { it.startsWith("tr") }
                val msg = when {
                    has(s.installedOnDeviceLanguages) -> "Türkçe internetsiz tanıma YÜKLÜ ✔"
                    has(s.pendingOnDeviceLanguages) -> "Türkçe internetsiz paket iniyor."
                    has(s.supportedOnDeviceLanguages) -> "Türkçe internetsiz tanıma destekleniyor ama paket yüklü değil."
                    has(s.onlineLanguages) -> "Türkçe sadece internetle tanınıyor."
                    else -> "Türkçe desteği bulunamadı."
                }
                Log.i(TAG, "RecognitionSupport: installed=${s.installedOnDeviceLanguages} supported=${s.supportedOnDeviceLanguages}")
                onResult(msg)
                r.destroy()
            }

            override fun onError(error: Int) {
                onResult("Destek kontrolü yapılamadı (hata $error).")
                r.destroy()
            }
        })
    }

    private fun recognizerIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
    }

    companion object {
        const val TAG = "Asistan"
        /** 11 = servis bağlantısı koptu, 5 = istemci hatası, 8 = tanıyıcı meşgul */
        private val RETRYABLE = setOf(11, SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
    }
}
