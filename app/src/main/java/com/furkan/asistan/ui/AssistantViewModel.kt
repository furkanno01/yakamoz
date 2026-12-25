package com.furkan.asistan.ui

import android.app.Application
import android.os.StatFs
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.furkan.asistan.AppContainer
import com.furkan.asistan.conversation.ChatMessage
import com.furkan.asistan.conversation.ConversationState
import com.furkan.asistan.conversation.Phase
import com.furkan.asistan.service.AssistantService
import com.furkan.asistan.settings.AppSettings
import com.furkan.asistan.wakeword.VoskModelManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SettingsState(
    val lowStorageMb: Long? = null,
    val apiKeyMasked: String = "",
    val groqKeyMasked: String = "",
    val claudeKeyMasked: String = "",
    val claudeModel: String = "",
    val model: String = "",
    val ttsEngine: String? = null,
    val diagnostic: String? = null,
    val availableModels: List<String> = emptyList(),
    val lastModel: String? = null,
    val modelStatus: String? = null,
    val wakeEnabled: Boolean = false,
    val wakePhrase: String = "",
    val wakeStatus: String? = null,
    val userName: String = "",
    val homeCity: String = "",
    /** Daha önce açık olan erişilebilirlik izni kapanmış (Android bazen güncellemeden sonra kapatır) */
    val accessibilityLost: Boolean = false,
)

data class UiState(
    val phase: Phase = Phase.IDLE,
    val sessionActive: Boolean = false,
    val partial: String = "",
    val messages: List<ChatMessage> = emptyList(),
    val s: SettingsState = SettingsState(),
    val pendingQuestion: String? = null,
    val hasImage: Boolean = false,
)

class AssistantViewModel(app: Application) : AndroidViewModel(app) {

    companion object { const val TAG = "Asistan" }

    init { AppContainer.init(app) }

    private val settings = AppContainer.settings
    private val assistant = AppContainer.assistant
    private val engine = AppContainer.engine
    private val voskModel = VoskModelManager(app)

    private val _settings = MutableStateFlow(SettingsState())

    val state: StateFlow<UiState> = combine(engine.state, _settings) { c: ConversationState, s: SettingsState ->
        UiState(c.phase, c.sessionActive, c.partial, c.messages, s, c.pendingQuestion, c.hasImage)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, UiState())

    /** Mikrofon seviyesi: yalnızca küre okur, ekranın geri kalanı yeniden çizilmez */
    val level: StateFlow<Float> = engine.level

    init {
        refreshSettings()
        val freeMb = StatFs(app.filesDir.path).availableBytes / (1024 * 1024)
        if (freeMb < 500) _settings.update { it.copy(lowStorageMb = freeMb) }
    }

    fun onMicClick() = engine.toggleSession()

    /** Tuş/kısayolla açıldı: oturum yoksa dinlemeye başla (mikrofon izni varsa). */
    fun listenNow() {
        val app = getApplication<Application>()
        if (androidx.core.content.ContextCompat.checkSelfPermission(app, android.Manifest.permission.RECORD_AUDIO)
            != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        if (!engine.state.value.sessionActive) engine.startSession(greet = false)
    }

    fun toggleWake() = setWakeEnabled(!settings.wakeEnabled, "")
    fun enableWake() { if (!settings.wakeEnabled) setWakeEnabled(true, "") }
    var listenOnOpen: Boolean
        get() = settings.listenOnOpen
        set(v) { settings.listenOnOpen = v }
    fun submitText(text: String) { showChat.value = true; engine.submitText(text) }
    fun clearChat() { engine.clearChat(); showChat.value = false }

    /** Durum çubuğundaki alarm simgesinden açıldı */
    val openAlarms = MutableStateFlow(false)

    /** Ana ekran mı sohbet mi: açılışta ve uzun aradan sonra hep ana ekran. */
    val showChat = MutableStateFlow(false)
    private var backgroundAt = 0L
    fun onAppBackground() { backgroundAt = System.currentTimeMillis() }
    fun onAppForeground() {
        val on = com.furkan.asistan.integration.AssistantAccessibilityService.isEnabled(getApplication())
        if (on) settings.accessibilitySeen = true
        _settings.update { it.copy(accessibilityLost = !on && settings.accessibilitySeen) }
        if (backgroundAt != 0L && System.currentTimeMillis() - backgroundAt > 2 * 60_000 && engine.state.value.phase == com.furkan.asistan.conversation.Phase.IDLE) showChat.value = false
        backgroundAt = 0L
    }
    /** Kamerayla sor: çekilen fotoğrafı küçült (en uzun kenar 1280 px) ve bir sonraki soruya ekle */
    val photoThumb = MutableStateFlow<android.graphics.Bitmap?>(null)
    fun onPhotoTaken(uri: android.net.Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val app = getApplication<Application>()
                    val src = android.graphics.ImageDecoder.createSource(app.contentResolver, uri)
                    val bmp = android.graphics.ImageDecoder.decodeBitmap(src) { d, info, _ ->
                        val (w, h) = info.size.width to info.size.height
                        val scale = minOf(1f, 1280f / maxOf(w, h))
                        d.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
                        d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                    }
                    val out = java.io.ByteArrayOutputStream()
                    bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
                    runCatching { java.io.File(app.cacheDir, "kamera/foto.jpg").delete() }
                    bmp to out.toByteArray()
                }.getOrNull()
            }
            if (result != null) { photoThumb.value = result.first; engine.attachImage(result.second) }
        }
    }
    fun clearPhoto() { photoThumb.value = null; engine.attachImage(null) }

    fun answerConfirmation(yes: Boolean) = engine.answerConfirmation(yes)
    fun historyDays(): Int = AppContainer.settings.historyDays
    fun setHistoryDays(days: Int) { AppContainer.settings.historyDays = days; engine.applyHistoryRetention() }
    fun testVoice() = engine.testVoice()
    fun checkSpeechSupport() = engine.checkSpeechSupport { msg -> _settings.update { it.copy(diagnostic = msg) } }

    // ---- ayarlar ----

    fun saveSettings(apiKey: String?, model: String, ttsEngine: String?) {
        val newKey = apiKey != null
        if (newKey) settings.apiKey = apiKey
        settings.model = model
        if (ttsEngine != settings.ttsEngine) {
            settings.ttsEngine = ttsEngine
            engine.reloadSpeaker()
        }
        refreshSettings()
        if (newKey) fetchModels()
    }

    fun clearApiKey() { settings.apiKey = null; refreshSettings() }
    fun saveGroqKey(k: String) { if (k.isNotBlank()) { settings.groqKey = k; refreshSettings() } }
    fun clearGroqKey() { settings.groqKey = null; refreshSettings() }
    fun saveClaudeKey(k: String) { if (k.isNotBlank()) { settings.claudeKey = k; refreshSettings() } }
    fun clearClaudeKey() { settings.claudeKey = null; refreshSettings() }
    fun setClaudeModel(m: String) { settings.claudeModel = m; refreshSettings() }

    fun fetchModels() {
        _settings.update { it.copy(modelStatus = "Modeller getiriliyor…") }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { assistant.gemini.listModels() } }
            result.onSuccess { list ->
                settings.availableModels = list
                _settings.update { it.copy(modelStatus = "${list.size} model bulundu. Otomatik modda sırayla denenir.") }
            }.onFailure { e ->
                _settings.update { it.copy(modelStatus = "Modeller alınamadı: ${e.message}") }
            }
            refreshSettings()
        }
    }

    // ---- uyandırma kelimesi ----

    /** Açılırken gerekiyorsa Vosk Türkçe modelini indirir (~35 MB, bir kez). */
    fun setWakeEnabled(enabled: Boolean, phrase: String) {
        if (phrase.isNotBlank()) settings.wakePhrase = phrase
        Log.i(TAG, "wake: etkin=$enabled ifade='${settings.wakePhrase}'")
        if (!enabled) {
            settings.wakeEnabled = false
            AssistantService.stop(getApplication())
            _settings.update { it.copy(wakeStatus = "Uyandırma kelimesi kapalı.") }
            refreshSettings(); return
        }
        // Anahtar hemen açık görünsün; model inene kadar "hazırlanıyor"
        settings.wakeEnabled = true
        refreshSettings()
        viewModelScope.launch {
            if (!voskModel.isReady()) {
                _settings.update { it.copy(wakeStatus = "Türkçe ses modeli indiriliyor (~35 MB)…") }
                Log.i(TAG, "wake: Vosk modeli indiriliyor")
                val r = withContext(Dispatchers.IO) {
                    runCatching { voskModel.download { pct -> _settings.update { s -> s.copy(wakeStatus = "Model indiriliyor… %$pct") } } }
                }
                if (r.isFailure) {
                    Log.e(TAG, "wake: model indirilemedi", r.exceptionOrNull())
                    settings.wakeEnabled = false
                    _settings.update { it.copy(wakeStatus = "Model indirilemedi: ${r.exceptionOrNull()?.message}") }
                    refreshSettings()
                    return@launch
                }
            }
            restartWakeService()
        }
    }

    /** İfade değişince veya ilk açılışta servisi (yeniden) başlatır. */
    private fun restartWakeService() {
        val app = getApplication<Application>()
        AssistantService.stop(app)
        val r = runCatching { AssistantService.start(app) }
        if (r.isFailure) Log.e(TAG, "wake: servis başlatılamadı", r.exceptionOrNull())
        _settings.update {
            it.copy(wakeStatus = if (r.isSuccess) "Dinleniyor: \"${settings.wakePhrase}\" de." else "Servis başlatılamadı: ${r.exceptionOrNull()?.message}")
        }
        refreshSettings()
    }

    fun dismissAccessibilityWarning() { settings.accessibilitySeen = false; _settings.update { it.copy(accessibilityLost = false) } }

    fun saveHomeCity(city: String) { settings.homeCity = city.trim().replaceFirstChar { it.titlecase(java.util.Locale.forLanguageTag("tr-TR")) }; refreshSettings() }

    /** Sorun bildir: günlük dosyasını hazırla, paylaşım ekranını aç */
    fun shareLog(open: (android.content.Intent) -> Unit) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            runCatching { withContext(Dispatchers.IO) { com.furkan.asistan.support.Diagnostics.collect(app) } }
                .onSuccess { open(com.furkan.asistan.support.Diagnostics.shareIntent(app, it)) }
                .onFailure { Log.w(TAG, "günlük hazırlanamadı", it) }
        }
    }

    fun saveUserName(name: String) { settings.userName = name; refreshSettings() }

    fun saveWakePhrase(phrase: String) {
        val p = phrase.trim()
        if (p.isEmpty() || p.lowercase() == settings.wakePhrase) return
        settings.wakePhrase = p
        Log.i(TAG, "wake: yeni ifade '${settings.wakePhrase}'")
        if (settings.wakeEnabled && voskModel.isReady()) restartWakeService() else refreshSettings()
    }

    private fun refreshSettings() {
        refreshPlain()
        // Anahtar çözme (Android Keystore) 50-300 ms sürebilir; ana thread'de yapılınca açılış takılıyordu
        viewModelScope.launch(Dispatchers.IO) {
            val a = AppSettings.mask(settings.apiKey); val g = AppSettings.mask(settings.groqKey); val c = AppSettings.mask(settings.claudeKey)
            _settings.update { it.copy(apiKeyMasked = a, groqKeyMasked = g, claudeKeyMasked = c) }
        }
    }

    private fun refreshPlain() = _settings.update {
        it.copy(
            claudeModel = settings.claudeModel,
            model = settings.model,
            ttsEngine = settings.ttsEngine,
            availableModels = settings.availableModels,
            lastModel = settings.lastWorkingModel,
            wakeEnabled = settings.wakeEnabled,
            wakePhrase = settings.wakePhrase,
            userName = settings.userName,
            homeCity = settings.homeCity,
        )
    }
}
