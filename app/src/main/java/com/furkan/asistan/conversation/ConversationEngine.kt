package com.furkan.asistan.conversation

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.furkan.asistan.Assistant
import com.furkan.asistan.integration.NotificationReader
import com.furkan.asistan.nlu.TurkishText
import com.furkan.asistan.settings.AppSettings
import com.furkan.asistan.voice.Speaker
import com.furkan.asistan.voice.SpeechInput
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Phase { IDLE, LISTENING, THINKING, SPEAKING }

data class ChatMessage(val fromUser: Boolean, val text: String, val source: String = "", val card: Map<String, String>? = null)

data class ConversationState(
    val phase: Phase = Phase.IDLE,
    val sessionActive: Boolean = false,
    val partial: String = "",
    val messages: List<ChatMessage> = emptyList(),
    /** Karar 1: ekranda Gönder/İptal kartı için bekleyen onay sorusu */
    val pendingQuestion: String? = null,
    /** Mikrofon seviyesi 0..1 (küre dalgası) */
    val level: Float = 0f,
    /** Kamerayla sor: bir sonraki soruya eklenecek fotoğraf var mı */
    val hasImage: Boolean = false,
)

/**
 * Konuşma oturumu (ARCHITECTURE §6.1): LISTENING → THINKING → SPEAKING → LISTENING …
 * Uygulama ekranı ve arka plan servisi (wake word) aynı motoru kullanır.
 * Tüm public metotlar ana thread'den çağrılmalıdır.
 */
class ConversationEngine(
    private val context: Context,
    private val settings: AppSettings,
    private val assistant: Assistant,
) {
    /** P0-5: Assistant.handle aynı anda iki kez çalışmasın (yazı + ses, bildirimden "Konuş" …) — istekler sıraya girer */
    private val assistantDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val main = Handler(Looper.getMainLooper())
    private val speech = SpeechInput(context)
    private var speaker = Speaker(context, settings.ttsEngine)

    private val history = HistoryLog(context) { settings.historyDays }
    private val _state = MutableStateFlow(ConversationState())
    // P0-4: beklenmeyen bir istisna uygulamayı çökertmesin; oturum IDLE'a dönsün
    private val crashGuard = CoroutineExceptionHandler { _, e ->
        Log.e(TAG, "beklenmeyen hata", e)
        _state.update { it.copy(phase = Phase.IDLE, sessionActive = false, partial = "") }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + crashGuard)

    init {
        // Geçmişi arka planda yükle (açılışta ana thread'de dosya okuma yok)
        scope.launch {
            history.prune() // Karar 3: eski kayıtları açılışta temizle
            val recent = withContext(Dispatchers.IO) { history.loadRecent() }
            _state.update { it.copy(messages = recent + it.messages) }
        }
    }
    val state: StateFlow<ConversationState> = _state

    /** Mikrofonu kullanıyor muyuz? Wake word servisi buna bakarak kendi kaydını durdurur. */
    val isBusy: Boolean get() = _state.value.sessionActive || _state.value.phase != Phase.IDLE

    fun toggleSession() {
        if (_state.value.sessionActive) endSession(say = null) else startSession(greet = false)
    }

    /** greet=true: uyandırma kelimesiyle başladı, önce "Dinliyorum." der. */
    fun startSession(greet: Boolean) {
        if (_state.value.sessionActive) return
        if (!speech.isAvailable) { addAssistant("Bu telefonda ses tanıma servisi bulunamadı.", "hata"); return }
        assistant.resetContext()
        _state.update { it.copy(sessionActive = true) }
        if (greet) {
            _state.update { it.copy(phase = Phase.SPEAKING) }
            speakThen("Dinliyorum.") { if (_state.value.sessionActive) listen() }
        } else listen()
    }

    fun submitText(text: String) {
        if (text.isBlank()) return
        speech.stop(); speaker.stop()
        _state.update { it.copy(sessionActive = false) }
        handleUtterance(text.trim(), continueListening = false)
    }

    fun endSession(say: String?) {
        speech.stop()
        _state.update { it.copy(sessionActive = false, partial = "") }
        if (say != null) {
            addAssistant(say, "yerel")
            _state.update { it.copy(phase = Phase.SPEAKING) }
            speakThen(say) { _state.update { it.copy(phase = Phase.IDLE) } }
        } else {
            speaker.stop()
            _state.update { it.copy(phase = Phase.IDLE) }
        }
    }

    private fun listen() {
        _state.update { it.copy(phase = Phase.LISTENING, partial = "") }
        speech.start(object : SpeechInput.Listener {
            override fun onReady() {}
            override fun onPartial(text: String) = _state.update { it.copy(partial = text) }
            override fun onLevel(db: Float) {
                val v = ((db + 2f) / 12f).coerceIn(0f, 1f)
                _state.update { it.copy(level = it.level * 0.5f + v * 0.5f) }
            }
            override fun onFinal(text: String) {
                _state.update { it.copy(partial = "") }
                handleUtterance(text, continueListening = true)
            }
            override fun onError(message: String, silence: Boolean) {
                if (!silence) addAssistant(message, "hata")
                endSession(say = null)
            }
        })
    }

    @Volatile private var pendingImage: ByteArray? = null

    /** Kamerayla sor: fotoğraf bir sonraki (yazılı ya da sesli) soruyla birlikte gönderilir. null = kaldır */
    fun attachImage(jpeg: ByteArray?) {
        pendingImage = jpeg
        _state.update { it.copy(hasImage = jpeg != null) }
    }

    private fun handleUtterance(text: String, continueListening: Boolean) {
        val image = pendingImage
        if (image != null) {
            pendingImage = null
            _state.update { it.copy(hasImage = false) }
            ChatMessage(true, "📷 $text").let { m -> history.append(m); _state.update { it.copy(messages = it.messages + m) } }
            _state.update { it.copy(phase = Phase.THINKING) }
            scope.launch {
                val reply = withContext(assistantDispatcher) {
                    runCatching { assistant.handleImage(text, image) }.getOrElse { e -> Log.e(TAG, "fotoğraf hatası", e); Assistant.Reply("Fotoğrafı inceleyemedim.", "hata") }
                }
                addAssistant(reply.text, reply.source, reply.sensitive, reply.card)
                _state.update { it.copy(phase = Phase.SPEAKING) }
                speakThen(reply.text) {
                    if (continueListening && _state.value.sessionActive) listen() else _state.update { it.copy(phase = Phase.IDLE) }
                }
            }
            return
        }
        ChatMessage(true, text).let { m -> history.append(m); _state.update { it.copy(messages = it.messages + m) } }
        val normalized = TurkishText.normalize(text)
        var command = text
        if (!assistant.awaitingConfirmation && normalized in STOP_PHRASES) {
            // P2-5: müzik çalarken "dur" oturumu kapatmak yerine müziği durdursun
            if (normalized in PAUSE_WORDS && isMediaPlaying()) command = "durdur"
            // Onay beklerken "tamam" = evet; oturumu kapatma
            else { endSession("Görüşürüz."); return }
        }

        _state.update { it.copy(phase = Phase.THINKING) }
        scope.launch {
            val reply = withContext(assistantDispatcher) {
                // P0-4: handle içindeki beklenmeyen hata çökme değil, sesli hata mesajı olsun
                runCatching { assistant.handle(command) }.getOrElse { e ->
                    Log.e(TAG, "asistan hatası", e)
                    Assistant.Reply("Bir hata oldu, tekrar dener misin?", "hata")
                }
            }
            addAssistant(reply.text, reply.source, reply.sensitive, reply.card)
            refreshPending()
            _state.update { it.copy(phase = Phase.SPEAKING) }
            speakThen(reply.text) {
                if (continueListening && _state.value.sessionActive) listen()
                else _state.update { it.copy(phase = Phase.IDLE) }
            }
        }
    }

    /**
     * P1-16: Ses motorunun "bitti" sinyali hiç gelmezse oturum SPEAKING'de takılmasın
     * (wake word kalıcı duraklıyordu). Bekçi süre dolunca konuşmayı keser ve devam eder.
     */
    private fun speakThen(text: String, then: () -> Unit) {
        val once = OnceCallback(then)
        val watchdog = Runnable {
            if (!once.hasFired) {
                Log.w(TAG, "konuşma bitti sinyali gelmedi; bekçi devam ettiriyor")
                runCatching { speaker.stop() }
                once.fire()
            }
        }
        main.postDelayed(watchdog, 30_000L + text.length * 120L)
        speaker.speak(text) { main.removeCallbacks(watchdog); once.fire() }
    }

    /** Olay rutini (kulaklık/şarj/araba): sohbet görünür, cevap sesli okunur. */
    fun runAutomatic(label: String, command: String) {
        if (isBusy) return
        ChatMessage(true, label).let { m -> history.append(m); _state.update { it.copy(messages = it.messages + m) } }
        _state.update { it.copy(phase = Phase.THINKING) }
        scope.launch {
            val reply = withContext(assistantDispatcher) {
                runCatching { assistant.handle(command) }.getOrElse { e -> Log.e(TAG, "olay rutini hatası", e); Assistant.Reply("Rutini çalıştırırken bir sorun oldu.", "hata") }
            }
            addAssistant(reply.text, reply.source, reply.sensitive, reply.card)
            refreshPending()
            _state.update { it.copy(phase = Phase.SPEAKING) }
            speakThen(reply.text) { _state.update { it.copy(phase = Phase.IDLE) } }
        }
    }

    /**
     * Yakamoz'un kendiliğinden sorduğu soru (sürüş modunda "Annen mesaj gönderdi, okuyayım mı?").
     * Soru sesli okunur, sonra cevap için dinlenir; "evet" denirse run çalışır.
     */
    fun offer(question: String, run: () -> com.furkan.asistan.tools.ToolResult) {
        if (isBusy) return
        assistant.offer(question, run)
        addAssistant(question, "yerel", sensitive = true)
        refreshPending()
        _state.update { it.copy(sessionActive = true, phase = Phase.SPEAKING) }
        speakThen(question) { if (_state.value.sessionActive && speech.isAvailable) listen() else _state.update { it.copy(phase = Phase.IDLE, sessionActive = false) } }
    }

    /** Ekransız/sessiz istek (Android Auto sohbeti): cevap TTS ile okunmaz, onResult'a verilir. */
    fun handleExternal(text: String, onResult: (String) -> Unit) {
        ChatMessage(true, "🚗 $text").let { m -> history.append(m); _state.update { it.copy(messages = it.messages + m) } }
        scope.launch {
            val reply = withContext(assistantDispatcher) {
                runCatching { assistant.handle(text) }.getOrElse { e -> Log.e(TAG, "araba isteği hatası", e); Assistant.Reply("Bir hata oldu, tekrar dener misin?", "hata") }
            }
            addAssistant(reply.text, reply.source, reply.sensitive, reply.card)
            refreshPending()
            onResult(reply.text)
        }
    }

    /** Onay kartını güncelle; süre dolunca (30 sn) kart kendiliğinden kalkar. */
    private fun refreshPending() {
        val q = assistant.pendingQuestion
        _state.update { it.copy(pendingQuestion = q) }
        main.removeCallbacks(pendingExpiry)
        if (q != null) main.postDelayed(pendingExpiry, 30_500L)
    }

    private val pendingExpiry = Runnable {
        if (assistant.pendingQuestion == null && _state.value.pendingQuestion != null) {
            _state.update { it.copy(pendingQuestion = null) }
            addAssistant("Onay süresi doldu, işlemi yapmadım.", "onay")
        }
    }

    /** Ekrandaki Gönder/İptal düğmeleri */
    fun answerConfirmation(yes: Boolean) {
        _state.update { it.copy(pendingQuestion = null) }
        submitText(if (yes) "evet" else "hayır")
    }

    fun applyHistoryRetention() = history.prune()

    private fun isMediaPlaying(): Boolean = runCatching {
        NotificationReader.mediaControllers(context).any { it.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING }
    }.getOrDefault(false)

    private fun addAssistant(text: String, source: String, sensitive: Boolean = false, card: Map<String, String>? = null) {
        val m = ChatMessage(false, text, source, card)
        // P1-22: okunan mesaj içerikleri diskteki geçmişe yazılmaz (ekranda görünür)
        history.append(if (sensitive) m.copy(text = "[mesaj içeriği kaydedilmedi]") else m)
        _state.update { it.copy(messages = it.messages + m) }
    }

    fun clearChat() {
        history.clear()
        _state.update { it.copy(messages = emptyList()) }
    }

    fun reloadSpeaker() {
        speaker.shutdown()
        speaker = Speaker(context, settings.ttsEngine)
    }

    fun testVoice() = speaker.speak(com.furkan.asistan.nlu.SmallTalk.withName("Merhaba {ad}, ben Yakamoz. Sesim böyle.", com.furkan.asistan.AppContainer.settings.userName))

    fun checkSpeechSupport(onResult: (String) -> Unit) = speech.checkTurkishSupport(onResult)

    companion object {
        private const val TAG = "Asistan"
        private val PAUSE_WORDS = setOf("dur", "durdur")
        private val STOP_PHRASES = setOf(
            "tamam", "tamam teşekkürler", "teşekkürler", "teşekkür ederim", "sağ ol", "sağol",
            "görüşürüz", "kapat", "yeter", "dur", "bu kadar", "tamam bu kadar", "iptal",
        )
    }
}
