package com.furkan.asistan

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.furkan.asistan.gemini.GeminiClient
import com.furkan.asistan.nlu.LocalCommandParser
import com.furkan.asistan.nlu.TurkishText
import com.furkan.asistan.settings.AppSettings
import com.furkan.asistan.nlu.SmallTalk
import com.furkan.asistan.nlu.Capabilities
import com.furkan.asistan.tools.LogMask
import com.furkan.asistan.tools.Origin
import com.furkan.asistan.tools.Prepared
import com.furkan.asistan.tools.RiskLevel
import com.furkan.asistan.tools.ToolCall
import com.furkan.asistan.tools.ToolCatalog
import com.furkan.asistan.tools.ToolExecutor
import com.furkan.asistan.tools.ToolPolicy
import com.furkan.asistan.tools.ToolResult

/**
 * Hibrit anlama akışı (ARCHITECTURE §5):
 * önce yerel ayrıştırıcı (offline), olmazsa Gemini function calling, internet yoksa dürüstçe söyler.
 *
 * Onay kapısı (SECURITY.md §2): RiskLevel.CONFIRM araçlar hemen çalışmaz; soru sorulur,
 * kullanıcının bir sonraki cevabı "evet" ise çalışır, "hayır" ise iptal edilir.
 */
class Assistant(
    private val context: Context,
    private val settings: AppSettings,
    val executor: ToolExecutor = ToolExecutor(context),
    private val parser: LocalCommandParser = LocalCommandParser(
        freshSenders = { com.furkan.asistan.integration.NotificationReader.freshReplySenders() }
    ),
) {
    val gemini = GeminiClient(
        apiKeyProvider = { settings.apiKey },
        modelCandidates = { settings.modelCandidates() },
        onModelWorked = { settings.lastWorkingModel = it },
        personalContext = { q -> listOfNotNull(settings.userName.takeIf { it.isNotBlank() }?.let { "Kullanıcının adı: $it" }, executor.memory.contextFor(q).takeIf { it.isNotBlank() }).joinToString("\n") },
    )

    val groq = com.furkan.asistan.gemini.GroqClient({ settings.groqKey }, { q -> gemini.systemText(q) })
    val claude = com.furkan.asistan.gemini.ClaudeClient({ settings.claudeKey }, { settings.claudeModel }, { q -> gemini.systemText(q) })
    init {
        // Web araması: önce Groq (anahtar varsa; Gemini kotası harcamaz), olmazsa Gemini + Google araması
        executor.webSearch = { q ->
            val today = java.text.SimpleDateFormat("d MMMM yyyy EEEE HH:mm", java.util.Locale.forLanguageTag("tr-TR")).format(java.util.Date())
            // Sıra: Claude → Groq → Gemini (anahtarı olan ve hata vermeyen ilk sağlayıcı)
            var last: Exception? = null
            var answer: String? = null
            if (settings.hasClaudeKey) answer = runCatching { claude.webAnswer(q, today) }.onFailure { last = it as? Exception; Log.w(TAG, "Claude web araması olmadı: ${it.message}") }.getOrNull()
            if (answer == null && settings.hasGroqKey) answer = runCatching { groq.webAnswer(q, today) }.onFailure { last = it as? Exception; Log.w(TAG, "Groq web araması olmadı: ${it.message}") }.getOrNull()
            if (answer == null && settings.hasApiKey) answer = gemini.webAnswer(q)
            answer ?: throw (last ?: GeminiClient.GeminiException("Yapay zekâ anahtarı yok"))
        }
    }
    /** Gemini'ye giden son turlar. ConversationEngine tek iş parçacığında çağırır; yine de kilitli (P0-5). */
    private val history = ArrayDeque<GeminiClient.Turn>()

    @Volatile private var pending: Prepared.Ready? = null
    @Volatile private var pendingSince = 0L

    // P0-6: güvenilmeyen içerik (okunan mesaj/haber) takibi
    private var turnNo = 0
    private var lastTaintTurn = -100
    @Volatile private var runTainted = false
    // P1-22: bu turda mesaj içeriği okundu mu (diske/geçmişe yazılmasın)
    @Volatile private var turnSensitive = false

    /** Onay bekleniyor mu? (Konuşma motoru "tamam"ı kapatma değil "evet" sayar.) */
    /** Ekranda gösterilecek onay sorusu (süre dolmadıysa). */
    val pendingQuestion: String? get() = if (awaitingConfirmation) pending?.question else null

    val awaitingConfirmation: Boolean
        get() = pending != null && System.currentTimeMillis() - pendingSince < CONFIRM_TIMEOUT_MS

    /** source: "yerel" | "gemini…" | "hata"; sensitive: okunan mesaj içeriği var (diske yazılmaz). */
    data class Reply(val text: String, val source: String, val sensitive: Boolean = false, val card: Map<String, String>? = null)

    /** Bu turda araçların ürettiği son arayüz kartı (hava, müzik) */
    @Volatile private var turnCard: Map<String, String>? = null

    /** Arka plan thread'inde çağrılmalı (ağ ve araç çalıştırma). */
    fun handle(userText: String): Reply {
        runTainted = false
        turnCard = null
        turnSensitive = false
        var note = ""
        // 1) Bekleyen onay varsa önce onu çöz
        pending?.let { p ->
            val expired = !awaitingConfirmation
            pending = null
            if (expired && classifyYesNo(userText) != null) {
                return remember(userText, Reply("Onay süresi doldu, işlemi yapmadım. Tekrar söyler misin?", "onay"))
            }
            if (!expired) when (classifyYesNo(userText)) {
                true -> {
                    // P0-4: onaylı işlemdeki istisna uygulamayı çökertmesin
                    val r = runCatching { p.run() }.getOrElse { e ->
                        Log.e(TAG, "onaylı işlem hatası", e)
                        ToolResult(false, "İşlemi yaparken bir sorun oldu, yapılmadı.")
                    }
                    Log.i(TAG, "onaylandı -> ${r.success}")
                    return remember(userText, Reply(r.message, "onay"))
                }
                false -> return remember(userText, Reply("Tamam, iptal ettim.", "onay"))
                null -> {
                    Log.i(TAG, "onay cevabı belirsiz, bekleyen işlem iptal edildi; yeni komut olarak işleniyor")
                    note = "Önceki işlemi yapmadım. "
                }
            }
        }

        // 2) Rutin mi? ("günaydın", kullanıcının tanımladıkları) → adımları sırayla çalıştır
        executor.memory.routineFor(userText)?.let { steps ->
            Log.i(TAG, "rutin: $userText -> $steps")
            val text = steps.map { step -> handleStep(step) }.filter { it.isNotBlank() }.joinToString(" ")
            val q = pending?.question?.let { " $it" } ?: ""
            return remember(userText, Reply(note + text + q, "rutin"))
        }

        // 2b) Selamlaşma/teşekkür: Gemini kotası harcanmasın (P1-11)
        SmallTalk.reply(userText, settings.userName)?.let { return remember(userText, Reply(note + it, "yerel")) }

        // 2c) "Neler yapabilirsin?" → yetenek tanıtımı (sesli özet + ekranda kart)
        if (Capabilities.isHelpRequest(userText)) return remember(userText, Reply(note + Capabilities.SPOKEN, "yerel", card = mapOf("type" to "help")))

        // 3) Normal akış
        val parsed = parser.parse(userText)
        Log.i(TAG, "yerel ayrıştırma: calls=${parsed.calls.map { it.name }} unmatched=${parsed.unmatched.size}")
        val localOk = parsed.fullyMatched || (parsed.calls.isNotEmpty() && LocalCommandParser.shouldRunPartial(parsed))
        val canGemini = online() && settings.hasAnyAiKey

        var reply = when {
            localOk -> {
                val results = runAll(parsed.calls, Origin.LOCAL)
                val local = Reply(results.joinToString(" ") { it.message }, "yerel")
                // P1-6: "en yakın eczaneyi ara" gibi isim bulunamadıysa (hiçbir şey yapılmadı) Gemini'ye sor
                if (canGemini && pending == null && shouldFallbackToGemini(results)) askGemini(userText) { local }
                else local
            }

            canGemini -> askGemini(userText) { why ->
                // P0-2: Gemini yoksa kısmi anlaşılan komutu (ör. "yemekten sonra annemi ara") ŞİMDİ çalıştırma
                when {
                    parsed.calls.isNotEmpty() && LocalCommandParser.shouldRunPartial(parsed) ->
                        Reply(runAll(parsed.calls, Origin.LOCAL).joinToString(" ") { it.message } + " " + why, "hata")
                    parsed.calls.isNotEmpty() ->
                        Reply("$why Cümlenin tamamını anlayamadığım için yanlış bir şey yapmamak adına hiçbir şey yapmadım.", "hata")
                    else -> Reply(why, "hata")
                }
            }

            parsed.calls.isNotEmpty() -> {
                val why = if (!settings.hasAnyAiKey) "yapay zekâ anahtarı girilmediği için" else "İnternet olmadığı için"
                Reply(
                    "Bunu tam anlayamadım ve $why yapay zekâya soramadım; yanlış bir şey yapmamak için hiçbir şey yapmadım. " +
                        "Anlamadığım kısım: ${parsed.unmatched.joinToString(", ")}.",
                    "yerel"
                )
            }

            !settings.hasAnyAiKey -> Reply("Bunu anlayamadım. Serbest cümleler için ayarlardan bir yapay zekâ anahtarı girmen gerekiyor.", "hata")
            else -> Reply("Bunu anlayamadım. İnternet olmadığı için sadece temel komutları yapabiliyorum.", "hata")
        }

        // 4) Bu turda onay gerektiren bir işlem hazırlandıysa son söz onay sorusudur
        pending?.let { reply = Reply(it.question, reply.source) }
        if (note.isNotEmpty()) reply = reply.copy(text = note + reply.text)
        return remember(userText, reply)
    }

    /** Gemini'ye sorar; hata olursa onFail(Türkçe açıklama) döner (ham İngilizce mesaj okunmaz, P1-13). */
    private fun askGemini(userText: String, onFail: (String) -> Reply): Reply {
        // Sıra: Claude → Groq → Gemini. Biri hata verirse sıradakine geçilir.
        if (settings.hasClaudeKey) {
            var ran = 0
            try {
                val t0 = System.currentTimeMillis()
                val a = claude.run(userText, historySnapshot(), { ran++; executeSafely(it, Origin.GEMINI) }, shouldStop = { pending != null })
                val secs = "%.1f".format(java.util.Locale.US, (System.currentTimeMillis() - t0) / 1000.0)
                val label = com.furkan.asistan.gemini.ClaudeClient.MODELS.firstOrNull { it.first == a.model }?.second ?: a.model
                return Reply(a.text, "claude · $label · $secs sn")
            } catch (e: Exception) {
                Log.w(TAG, "Claude hatası, sıradakine geçiliyor: ${e.message}")
                if (pending != null) return Reply("", "claude")
                // Claude bir işlem yaptıktan sonra koptuysa başka modele verme (aynı işlem iki kez yapılmasın)
                if (ran > 0) return onFail("İsteğinin bir kısmını yaptım ama sonra Claude'a ulaşamadım; tekrar dener misin?")
                if (!settings.hasGroqKey && !settings.hasApiKey) return onFail(e.message ?: "Claude'a ulaşılamadı.")
            }
        }
        if (settings.hasGroqKey) {
            try {
                val t0 = System.currentTimeMillis()
                val a = groq.run(userText, historySnapshot(), { executeSafely(it, Origin.GEMINI) }, shouldStop = { pending != null })
                val secs = "%.1f".format(java.util.Locale.US, (System.currentTimeMillis() - t0) / 1000.0)
                return Reply(a.text, "groq · ${a.model.substringAfter('/')} · $secs sn")
            } catch (e: Exception) {
                Log.w(TAG, "Groq hatası, Gemini'ye geçiliyor: ${e.message}")
                if (!settings.hasApiKey) return onFail(e.message ?: "Groq'a ulaşılamadı.")
            }
        }
        return askGeminiOnly(userText, onFail)
    }

    private fun askGeminiOnly(userText: String, onFail: (String) -> Reply): Reply = try {
        val t0 = System.currentTimeMillis()
        val a = gemini.run(userText, historySnapshot(), { executeSafely(it, Origin.GEMINI) }, shouldStop = { pending != null })
        val secs = "%.1f".format(java.util.Locale.US, (System.currentTimeMillis() - t0) / 1000.0)
        Reply(a.text, "gemini · ${a.model} · $secs sn")
    } catch (e: Exception) {
        Log.w(TAG, "Gemini hatası", e)
        onFail(GeminiClient.userMessage(e))
    }

    /** Rutin adımı: önce yerel, olmazsa (internet varsa) Gemini. Onay isteyen adımda durur. */
    private fun handleStep(step: String): String {
        if (pending != null) return ""
        val p = parser.parse(step)
        if (p.fullyMatched) return runAll(p.calls, Origin.LOCAL).joinToString(" ") { it.message }
        if (online() && settings.hasAnyAiKey) return runCatching {
            if (settings.hasClaudeKey) runCatching { claude.run(step, emptyList(), { executeSafely(it, Origin.GEMINI) }, shouldStop = { pending != null }).text }
                .getOrElse { if (settings.hasGroqKey) groq.run(step, emptyList(), { executeSafely(it, Origin.GEMINI) }, shouldStop = { pending != null }).text
                    else if (settings.hasApiKey) gemini.run(step, emptyList(), { executeSafely(it, Origin.GEMINI) }, shouldStop = { pending != null }).text else throw it }
            else if (settings.hasGroqKey) runCatching { groq.run(step, emptyList(), { executeSafely(it, Origin.GEMINI) }, shouldStop = { pending != null }).text }
                .getOrElse { if (settings.hasApiKey) gemini.run(step, emptyList(), { executeSafely(it, Origin.GEMINI) }, shouldStop = { pending != null }).text else throw it }
            else gemini.run(step, emptyList(), { executeSafely(it, Origin.GEMINI) }, shouldStop = { pending != null }).text
        }.getOrElse { "$step adımını yapamadım." }
        return "$step adımını internetsiz yapamadım."
    }

    private fun historySnapshot(): List<GeminiClient.Turn> = synchronized(history) { history.toList() }

    private fun remember(userText: String, reply: Reply): Reply {
        val r0 = if (turnSensitive && !reply.sensitive) reply.copy(sensitive = true) else reply
        val r = if (r0.card == null && turnCard != null) r0.copy(card = turnCard) else r0
        synchronized(history) {
            turnNo++
            if (runTainted) lastTaintTurn = turnNo
            history.addLast(GeminiClient.Turn("user", userText))
            history.addLast(GeminiClient.Turn("model", redactForHistory(r.text, r.sensitive)))
            while (history.size > 12) history.removeFirst()
        }
        return r
    }

    /** Kamerayla sor. Arka plan thread'inde çağrılmalı. Sıra: Claude → Gemini (Groq görsel desteklemiyor). */
    fun handleImage(question: String, jpeg: ByteArray): Reply {
        val q = question.ifBlank { "Bu fotoğrafta ne var?" }
        if (!online()) return Reply("Fotoğrafı inceleyebilmem için internet gerekiyor.", "hata")
        if (!settings.hasClaudeKey && !settings.hasApiKey) return Reply("Fotoğrafları inceleyebilmem için Ayarlar'dan Claude ya da Gemini anahtarı girmen gerekiyor.", "hata")
        val t0 = System.currentTimeMillis()
        fun secs() = "%.1f".format(java.util.Locale.US, (System.currentTimeMillis() - t0) / 1000.0)
        if (settings.hasClaudeKey) {
            runCatching { claude.vision(q, jpeg) }.onSuccess { return remember("📷 $q", Reply(it, "claude · fotoğraf · ${secs()} sn")) }
                .onFailure { Log.w(TAG, "Claude fotoğraf hatası: ${it.message}") }
        }
        if (settings.hasApiKey) {
            return runCatching { Reply(gemini.vision(q, jpeg), "gemini · fotoğraf · ${secs()} sn") }
                .getOrElse { Reply(GeminiClient.userMessage(it as? Exception ?: Exception(it)), "hata") }
                .let { remember("📷 $q", it) }
        }
        return Reply("Fotoğrafı inceleyemedim, birazdan tekrar dener misin?", "hata")
    }

    /** Yakamoz'un kendiliğinden sorduğu evet/hayır sorusu (ör. sürüş modunda mesajı okuyayım mı?) */
    fun offer(question: String, run: () -> ToolResult) {
        pending = Prepared.Ready(question, run)
        pendingSince = System.currentTimeMillis()
    }

    fun resetContext() {
        synchronized(history) { history.clear(); lastTaintTurn = -100 }
        pending = null
    }

    private fun runAll(calls: List<ToolCall>, origin: Origin): List<ToolResult> =
        calls.map { executeSafely(it, origin) }

    private fun executeSafely(call: ToolCall, origin: Origin): ToolResult {
        val spec = ToolCatalog.get(call.name)
        val tainted = runTainted || synchronized(history) { turnNo - lastTaintTurn < TAINT_TURNS }
        if (ToolPolicy.needsConfirmation(call.name, spec?.risk == RiskLevel.CONFIRM, origin, tainted)) {
            // P1-14: aynı turda ikinci onaylı işlem birincisini ezmesin
            if (pending != null) return ToolResult(false, "Aynı anda tek onaylı işlem yapabilirim; önce bekleyen işlemi onaylat.")
            val prepared = if (spec?.risk == RiskLevel.CONFIRM) executor.prepare(call) else executor.prepareGeneric(call)
            return when (prepared) {
                is Prepared.Fail -> prepared.result
                is Prepared.Ready -> {
                    pending = prepared; pendingSince = System.currentTimeMillis()
                    Log.i(TAG, "onay bekleniyor: ${call.name} (kaynak=$origin, tainted=$tainted)")
                    ToolResult(
                        false,
                        "ONAY BEKLENİYOR: İşlem henüz YAPILMADI. Kullanıcıya sadece şunu sor ve dur: \"${prepared.question}\""
                    )
                }
            }
        }
        val r = executor.execute(call)
        if (r.card != null) turnCard = r.card
        if (r.success && call.name in ToolPolicy.TAINT_SOURCES) runTainted = true
        if (r.success && call.name == "read_messages") turnSensitive = true
        Log.i(TAG, "araç ${call.name} ${LogMask.args(call)} -> ${r.success}: ${LogMask.result(call.name, r.message)}")
        return r
    }

    private fun online(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    companion object {
        const val TAG = "Asistan"
        private const val CONFIRM_TIMEOUT_MS = 30_000L
        /** Güvenilmeyen içerik bu kadar tur boyunca Gemini geçmişinde kalır (history 12 kayıt = 6 tur). */
        private const val TAINT_TURNS = 6

        private val NO = Regex("(?:^|\\s)(hayır|hayir|iptal|vazgeç|vazgec|gönderme|yapma|arama|istemiyorum|dur|bekle|yok|olmaz)(?:\\s|$)")
        private val YES = Regex("(?:^|\\s)(evet|gönder|tamam|olur|onaylıyorum|onayla|yaz|ara|doğru|aynen|he|peki|tabii|tabi|yap|kesinlikle)(?:\\s|$)")
        /** P0-3: onay cümlesinde düzeltme varsa ("evet ama geldim yaz") onay sayılmaz */
        private val CORRECTION = Regex("(?:^|\\s)(ama|fakat|yalnız|yerine|değil|degil|düzelt|değiştir|degistir|şöyle|şunu|başka|yanlış|yanlis)(?:\\s|$)")
        /** Cümle SADECE onay kelimelerinden oluşmalı */
        private val YES_ONLY = Regex("^(?:(?:evet|evt|gönder|gönderebilirsin|tamam|tamamdır|olur|onaylıyorum|onayla|onay|doğru|aynen|peki|tabii|tabi|kesinlikle|lütfen|yap|yapabilirsin|ara|yaz|he|hı hı|hıhı|okey|ok|kaydet|kayıt et|kaydedebilirsin|ekle|kur|başlat|aç|sil|çal|devam|devam et|olsun|öyle|öyle olsun|evet evet)\\s*)+$")

        /** true = evet, false = hayır, null = belirsiz (yeni komut olabilir; bekleyen işlem yapılmaz) */
        fun classifyYesNo(text: String): Boolean? {
            val t = TurkishText.normalize(text)
            if (t.split(' ').size > 5) return null
            val hasNo = NO.containsMatchIn(t)
            val hasYes = YES.containsMatchIn(t)
            if (hasNo && !hasYes) return false
            if (CORRECTION.containsMatchIn(t)) return null
            if (hasNo) return false // "yok yok gönder": karışık → güvenli taraf, iptal
            if (YES_ONLY.matches(t)) return true
            return null
        }

        /** P1-6: Tüm yerel sonuçlar "bulunamadı" ise (hiçbir şey yapılmadı) Gemini'ye sorulabilir. */
        fun shouldFallbackToGemini(results: List<ToolResult>): Boolean =
            results.isNotEmpty() && results.all { it.code == ToolResult.Code.NOT_FOUND }

        /** P1-22: okunan mesaj içerikleri sonraki Gemini isteklerine taşınmaz. */
        fun redactForHistory(text: String, sensitive: Boolean): String =
            if (sensitive) "(Mesajlar sesli okundu; içerikleri burada saklanmadı.)" else text
    }
}
