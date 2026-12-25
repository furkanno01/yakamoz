package com.furkan.asistan.settings

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.furkan.asistan.gemini.GeminiClient
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Ayarlar. API anahtarı Android Keystore (AES-GCM) ile şifrelenip saklanır (SECURITY.md §4).
 * Anahtar hiçbir zaman loglanmaz.
 */
class AppSettings(context: Context) {

    private val prefs = context.getSharedPreferences("asistan_settings", Context.MODE_PRIVATE)

    /** Kullanıcının tercih ettiği model; boş = otomatik */
    var model: String
        get() = prefs.getString(KEY_MODEL, null)?.trim() ?: ""
        set(v) = prefs.edit().putString(KEY_MODEL, v.trim()).apply()

    /** En son başarılı yanıt veren model (otomatik modda ilk denenir) */
    var lastWorkingModel: String?
        get() = prefs.getString(KEY_LAST_MODEL, null)
        set(v) = prefs.edit().putString(KEY_LAST_MODEL, v).apply()

    /** Anahtarla kullanılabildiği doğrulanmış modeller (Ayarlar > Modelleri getir) */
    var availableModels: List<String>
        get() = prefs.getString(KEY_MODELS, null)?.split(',')?.filter { it.isNotBlank() } ?: emptyList()
        set(v) = prefs.edit().putString(KEY_MODELS, v.joinToString(",")).apply()

    /** Deneme sırası: son çalışan → tercih → anahtarın modelleri → varsayılan liste (yoğunlukta 503 veren modeli her seferinde beklememek için) */
    fun modelCandidates(): List<String> =
        (listOf(lastWorkingModel ?: "", model) + availableModels.ifEmpty { GeminiClient.DEFAULT_MODELS })
            .filter { it.isNotBlank() }.distinct()

    /** null = sistem varsayılanı, "com.samsung.SMT", "com.google.android.tts" */
    var ttsEngine: String?
        get() = prefs.getString(KEY_TTS, null)
        set(v) = prefs.edit().putString(KEY_TTS, v).apply()

    /** P2-6: çözülmüş anahtar RAM'de tutulur (her istekte Keystore çağrısı olmasın). Diske/loga yazılmaz. */
    @Volatile private var cachedKey: String? = null

    var apiKey: String?
        get() {
            cachedKey?.let { return it }
            val v = prefs.getString(KEY_API, null)?.let { decrypt(it) }
            cachedKey = v // çözülemediyse null kalır, sonraki çağrıda yeniden denenir
            return v
        }
        set(v) {
            // Anahtar değişince eski model listesi geçersiz olabilir
            prefs.edit().remove(KEY_MODELS).remove(KEY_LAST_MODEL).apply()
            if (v.isNullOrBlank()) prefs.edit().remove(KEY_API).apply()
            else prefs.edit().putString(KEY_API, encrypt(v.trim())).apply()
            cachedKey = null
        }

    @Volatile private var cachedGroq: String? = null

    /** Groq anahtarı (isteğe bağlı). Gemini anahtarıyla aynı şekilde Keystore ile şifreli saklanır. */
    var groqKey: String?
        get() {
            cachedGroq?.let { return it }
            return prefs.getString("groq_api_key_enc", null)?.let { decrypt(it) }.also { cachedGroq = it }
        }
        set(v) {
            if (v.isNullOrBlank()) prefs.edit().remove("groq_api_key_enc").apply()
            else prefs.edit().putString("groq_api_key_enc", encrypt(v.trim())).apply()
            cachedGroq = null
        }

    val hasGroqKey: Boolean get() = groqKey != null

    @Volatile private var cachedClaude: String? = null

    /** Claude (Anthropic) anahtarı (isteğe bağlı, kullandıkça öde). Keystore ile şifreli saklanır. */
    var claudeKey: String?
        get() {
            cachedClaude?.let { return it }
            return prefs.getString("claude_api_key_enc", null)?.let { decrypt(it) }.also { cachedClaude = it }
        }
        set(v) {
            if (v.isNullOrBlank()) prefs.edit().remove("claude_api_key_enc").apply()
            else prefs.edit().putString("claude_api_key_enc", encrypt(v.trim())).apply()
            cachedClaude = null
        }

    val hasClaudeKey: Boolean get() = claudeKey != null

    /** Seçili Claude modeli */
    var claudeModel: String
        get() = prefs.getString("claude_model", null)?.takeIf { it.isNotBlank() }?.let { OLD_CLAUDE[it] ?: it } ?: com.furkan.asistan.gemini.ClaudeClient.DEFAULT_MODEL
        set(v) = prefs.edit().putString("claude_model", v).apply()

    /** Sürüş modu: arabaya binince kısa cevaplar, mesajları sorma, Android Auto sohbeti */
    var drivingMode: Boolean
        get() = prefs.getBoolean("driving_mode", true)
        set(v) = prefs.edit().putBoolean("driving_mode", v).apply()

    /** Sürüşte gelen mesajı sesli haber ver */
    var driveAnnounce: Boolean
        get() = prefs.getBoolean("drive_announce", true)
        set(v) = prefs.edit().putBoolean("drive_announce", v).apply()

    /** Arabanın Bluetooth adı (ilk Android Auto bağlantısında öğrenilir, elle de girilebilir) */
    var carBtName: String
        get() = prefs.getString("car_bt_name", "") ?: ""
        set(v) = prefs.edit().putString("car_bt_name", v.trim()).apply()

    /** Herhangi bir yapay zekâ anahtarı var mı */
    val hasAnyAiKey: Boolean get() = hasApiKey || hasGroqKey || hasClaudeKey

    /** Anahtar kayıtlı VE çözülebiliyor mu (çözme başarısızken "girilmemiş" demek daha doğru). */
    val hasApiKey: Boolean get() = apiKey != null

    var wakeEnabled: Boolean
        get() = prefs.getBoolean(KEY_WAKE, false)
        set(v) = prefs.edit().putBoolean(KEY_WAKE, v).apply()

    /** Uygulama (ör. yan tuşa çift basınca) açılınca hemen dinlemeye başla */
    var listenOnOpen: Boolean
        get() = prefs.getBoolean("listen_on_open", false)
        set(v) = prefs.edit().putBoolean("listen_on_open", v).apply()

    /** Asistanın hitap edeceği ad (boş = adsız hitap) */
    var userName: String
        get() = prefs.getString("user_name", "") ?: ""
        set(v) = prefs.edit().putString("user_name", v.trim().take(30)).apply()

    /** Hava durumu ve yapay zekâ için şehir; boşsa ilk hava sorusunda sorulur */
    var homeCity: String
        get() = prefs.getString("home_city", "") ?: ""
        set(v) = prefs.edit().putString("home_city", v.trim().take(40)).apply()

    /** Erişilebilirlik izni bir kez açıldı mı (sonradan kapanırsa ana ekranda uyarmak için) */
    var accessibilitySeen: Boolean
        get() = prefs.getBoolean("acc_seen", false)
        set(v) = prefs.edit().putBoolean("acc_seen", v).apply()

    /** Alarmları Yakamoz çalar (erişilebilirlik gerekmez); kapalıysa telefonun Saat uygulamasına kurulur */
    var ownAlarms: Boolean
        get() = prefs.getBoolean("own_alarms", true)
        set(v) = prefs.edit().putBoolean("own_alarms", v).apply()

    /** Başka uygulamadayken konuşma balonu göster */
    var floatingOrb: Boolean
        get() = prefs.getBoolean("floating_orb", true)
        set(v) = prefs.edit().putBoolean("floating_orb", v).apply()

    init {
        // 0.8 ve öncesinde varsayılan şehir herkeste Bursa'ydı: güncelleyen kullanıcıda değişmesin, yeni kurulumda sorulsun
        if (!prefs.contains("home_city")) homeCity = if (prefs.all.isNotEmpty()) "Bursa" else ""
    }

    /** Karar 3: konuşma kaydı saklama süresi (gün). 0 = hiç kaydetme. Varsayılan 30. */
    var historyDays: Int
        get() = prefs.getInt("history_days", 30)
        set(v) = prefs.edit().putInt("history_days", v).apply()

    /** Uyandırma ifadesi; Vosk Türkçe sözlüğündeki kelimelerden oluşmalı */
    var wakePhrase: String
        get() = prefs.getString(KEY_WAKE_PHRASE, null)?.takeIf { it.isNotBlank() } ?: "hey yakamoz"
        set(v) = prefs.edit().putString(KEY_WAKE_PHRASE, v.trim().lowercase(java.util.Locale.forLanguageTag("tr-TR"))).apply()

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val out = c.iv + c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String? = runCatching {
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        String(c.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
    }.getOrNull()

    companion object {
        private val OLD_CLAUDE = mapOf("claude-sonnet-5-5" to "claude-sonnet-5-6", "claude-opus-5-5" to "claude-opus-5-6")
        private const val ALIAS = "asistan_api_key"
        private const val KEY_API = "gemini_api_key_enc"
        private const val KEY_MODEL = "gemini_model"
        private const val KEY_TTS = "tts_engine"
        private const val KEY_LAST_MODEL = "gemini_last_model"
        private const val KEY_WAKE = "wake_enabled"
        private const val KEY_WAKE_PHRASE = "wake_phrase"
        private const val KEY_MODELS = "gemini_models"

        fun mask(key: String?): String = when {
            key.isNullOrBlank() -> "girilmedi"
            key.length <= 8 -> "****"
            else -> key.take(4) + "…" + key.takeLast(3)
        }
    }
}
