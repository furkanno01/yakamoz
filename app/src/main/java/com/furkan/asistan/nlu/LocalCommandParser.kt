package com.furkan.asistan.nlu

import com.furkan.asistan.tools.ToolCall
import java.util.Locale

/** Unicode-aware regex: Türkçe harfler (ç, ş, ı...) \\b ve \\w için kelime harfi sayılır. */
internal fun rx(pattern: String): Regex =
    RX_CACHE[pattern] ?: Regex(if (UNICODE_FLAG_SUPPORTED) "(?U)$pattern" else pattern).also { RX_CACHE[pattern] = it }

/** Derlenmiş kalıplar saklanır: eskiden her cümlede 150+ kalıp yeniden derleniyordu. */
private val RX_CACHE = java.util.concurrent.ConcurrentHashMap<String, Regex>()

/**
 * JVM'de \w varsayılan olarak sadece ASCII'dir, (?U) gerekir.
 * Android (ICU) ise \w'yi zaten Unicode yorumlar ve (?U) bayrağını desteklemez (exception atar).
 */
private val UNICODE_FLAG_SUPPORTED: Boolean =
    System.getProperty("java.vm.name") != "Dalvik" &&
        runCatching { Regex("(?U)^(a|b)\\w*\\b$") }.isSuccess

/**
 * Türkçe kural tabanlı komut ayrıştırıcı (ARCHITECTURE §5). İnternetsiz çalışır.
 * Android API'si kullanmaz; unit test ile doğrulanır.
 */
class LocalCommandParser(
    /** Son birkaç dakikada mesaj atan ve bildirimi hâlâ duran kişiler (kısa "… yaz" = ona cevap). */
    private val freshSenders: () -> List<String> = { emptyList() },
    /** Bugünün tarihi (hava "cumartesi", saatli hatırlatma). Testte sabitlenebilir. Son parametre kalsın (sondaki lambda). */
    private val today: () -> java.util.Calendar = { java.util.Calendar.getInstance() },
) {

    data class Result(val calls: List<ToolCall>, val unmatched: List<String>) {
        val fullyMatched: Boolean get() = calls.isNotEmpty() && unmatched.isEmpty()
    }

    fun parse(text: String): Result {
        val normalized = TurkishText.normalize(text)
        if (normalized.isBlank()) return Result(emptyList(), emptyList())
        // Liste/not/hatırlatma içinde "ve" geçebilir ("süt ve ekmek"): bölmeden önce bütün cümleyi dene
        parseWhole(normalized)?.let { return Result(listOf(it), emptyList()) }
        // P0-2: zamanlı/koşullu cümleler ("yemekten sonra annemi ara", "10 dakika sonra feneri kapat")
        // yerelde ŞİMDİ çalıştırılmaz; bütün cümle Gemini'ye gider.
        if (isDeferred(normalized)) return Result(emptyList(), listOf(normalized))
        // "ahmet ve mehmeti ara": birden çok kişi → tahmin etme (eskiden sadece mehmet aranıyordu)
        MULTI_CALL.find(normalized)?.let { if (parseSegment(it.groupValues[1]) == null) return Result(emptyList(), listOf(normalized)) }
        val calls = mutableListOf<ToolCall>()
        val unmatched = mutableListOf<String>()
        for (segment in split(normalized)) {
            val call = parseSegment(segment)
            if (call != null) calls += call else unmatched += segment
        }
        return Result(calls, unmatched)
    }

    private fun split(s: String): List<String> =
        s.split(rx("\\s*(?:,|;|\\bve sonra\\b|\\bardından\\b|\\bdaha sonra\\b|\\bsonra da\\b|\\bsonra\\b|\\bve\\b)\\s*"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    private fun parseWhole(s: String): ToolCall? {
        if (rx("^(?:bunu |şunu |onu |son (?:işlemi|yaptığını|yaptığın şeyi) |yaptığını |az önceki(?:ni| işlemi)? )?geri al(?:ır mısın|sana)?$").matches(s)) return ToolCall("undo_last")
        parsePlace(s)?.let { return it }
        parseRepeating(s)?.let { return it }
        // ---- listeler ----
        rx("^(.+?) listesine (.+?) (?:ekle|ekler misin|yaz|kaydet)$").find(s)?.let {
            return ToolCall("add_to_list", mapOf("list" to it.groupValues[1], "items" to it.groupValues[2]))
        }
        rx("^(.+?) listesinden (.+?) (?:sil|çıkar|kaldır)$").find(s)?.let {
            return ToolCall("remove_from_list", mapOf("list" to it.groupValues[1], "item" to TurkishText.stripCaseSuffix(it.groupValues[2])))
        }
        rx("^(.+?) (?:listemi|listesini) (?:oku|söyle)$|^(.+?) (?:listemde|listesinde) ne(?:ler)? var$").find(s)?.let {
            val name = it.groupValues[1].ifEmpty { it.groupValues[2] }
            return ToolCall("read_list", mapOf("list" to name))
        }
        rx("^(?:(.+?) (?:listemi|listesini|listesinin tamamını)|(?:bütün )?listemi) (?:sil|temizle|boşalt)$").find(s)?.let {
            return ToolCall("clear_list", mapOf("list" to it.groupValues[1].ifEmpty { "alışveriş" }))
        }
        if (rx("^listelerim(?:i oku|i söyle)?$").matches(s)) return ToolCall("read_list")
        // P1-10: "listeme süt ekle", "alışverişe süt ekle", "süt ekle alışveriş listesine"
        rx("^(?:listeme|listeye) (.+?) (?:ekle|yaz)$").find(s)?.let {
            return ToolCall("add_to_list", mapOf("list" to "alışveriş", "items" to it.groupValues[1]))
        }
        rx("^(alışveriş|market)'?(?:e|a) (.+?) (?:ekle|yaz)$").find(s)?.let {
            return ToolCall("add_to_list", mapOf("list" to "alışveriş", "items" to it.groupValues[2]))
        }
        rx("^(.+?) (?:ekle|yaz) (.+?) listesine$").find(s)?.let {
            return ToolCall("add_to_list", mapOf("list" to it.groupValues[2], "items" to it.groupValues[1]))
        }
        // ---- gelen mesaja kısa cevap ----
        parseReply(s)?.let { return it }
        // ---- notlar ----
        rx("^not (?:al|et|tut):? (.+)$").find(s)?.let { return ToolCall("add_note", mapOf("text" to it.groupValues[1])) }
        rx("^(.+?) diye (?:bir )?not (?:al|et|tut)$").find(s)?.let { return ToolCall("add_note", mapOf("text" to it.groupValues[1])) }
        if (rx("^notlarım(?:ı)?(?: oku| söyle| neler)?$").matches(s)) return ToolCall("read_notes")
        rx("^(.+?) (?:notu|notunu) (?:sil|kaldır)$").find(s)?.let {
            return ToolCall("remove_from_list", mapOf("list" to "notlar", "item" to it.groupValues[1]))
        }
        rx("^(.+?) (?:diye )?not (?:al|et|tut)$").find(s)?.let { return ToolCall("add_note", mapOf("text" to it.groupValues[1])) }
        // ---- kişisel hafıza ----
        // "sonra" kelimesinden bölünmeden önce
        parseRelativeAlarm(s)?.let { return it }
        // "annem rehberdeki Ayşe", "eşim rehberde Deniz diye kayıtlı"
        rx("^(?:benim )?(\\S+(?: \\S+)?) rehberde(?:ki)? (.+?)(?: kişisi)?(?: (?:diye|olarak) kayıtlı)?$").find(s)?.let {
            if (!rx("\\b(?:ara|yaz|oku|bul|var|kim|kaç|sil|ekle)\\b|\\b(?:mı|mi|mu|mü)\\b").containsMatchIn(it.groupValues[2]))
                return ToolCall("set_contact_alias", mapOf("alias" to it.groupValues[1], "contact_name" to it.groupValues[2]))
        }
        rx("^(?:bunu hatırla|bunu aklında tut|unutma):? (.+)$").find(s)?.let { return ToolCall("remember_fact", mapOf("fact" to it.groupValues[1])) }
        rx("^(.+?) (?:olduğunu |bunu |şunu )?(?:hatırla|aklında tut)$").find(s)?.let { return ToolCall("remember_fact", mapOf("fact" to it.groupValues[1])) }
        if (rx("^(?:benim hakkımda )?ne(?:leri)? (?:hatırlıyorsun|biliyorsun)$|^hafızanda ne(?:ler)? var$|^hafızanı oku$").matches(s)) return ToolCall("list_memory")
        rx("^(.+?) (?:bilgisini |hakkındakini |ile ilgili bilgiyi )?unut$").find(s)?.let {
            // P1-7: "onu unut", "her şeyi unut" → konu belirsiz, tahmin etme (Gemini sorsun)
            val topic = it.groupValues[1].trim()
            if (topic in com.furkan.asistan.memory.MemoryMatch.VAGUE_TOPICS) return null
            return ToolCall("forget_fact", mapOf("topic" to topic))
        }
        if (rx("^rutinlerim(?:i oku| neler)?$").matches(s)) return ToolCall("list_memory")
        // ---- hatırlatma (göreli süre; saatli olanlar Gemini'ye) ----
        rx("^(?:bana )?(\\d+) (dakika|saat) sonra (?:bana )?(.+?) (?:diye )?hatırlat(?:ır mısın|sana)?$").find(s)?.let {
            val mins = it.groupValues[1].toInt() * if (it.groupValues[2] == "saat") 60 else 1
            return ToolCall("set_reminder", mapOf("text" to reminderText(it.groupValues[3]), "in_minutes" to mins))
        }
        rx("^(?:bana )?(.+?) (?:diye )?(\\d+) (dakika|saat) sonra hatırlat(?:ır mısın|sana)?$").find(s)?.let {
            val mins = it.groupValues[2].toInt() * if (it.groupValues[3] == "saat") 60 else 1
            return ToolCall("set_reminder", mapOf("text" to reminderText(it.groupValues[1]), "in_minutes" to mins))
        }
        rx("^(\\d+) (dakika|saat) sonra (?:bir |bana )?(.+?) hatırlatması(?: kur| ekle| yap)?$").find(s)?.let {
            val mins = it.groupValues[1].toInt() * if (it.groupValues[2] == "saat") 60 else 1
            return ToolCall("set_reminder", mapOf("text" to it.groupValues[3], "in_minutes" to mins))
        }
        // P1-9: saatli hatırlatma: "yarın sabah 9'da toplantıyı hatırlat", "akşam 8'de bana ilacımı içmeyi hatırlat"
        rx("^((?:(?:bugün|yarın|öbür gün) )?(?:(?:sabah|öğlen|öğleden sonra|akşam|gece) )?(?:saat )?\\d{1,2}(?:[:.]\\d{2})?(?:'?(?:de|da|te|ta))?(?: buçuk(?:ta)?)?) (?:bana )?(.+?) (?:diye )?hatırlat(?:ır mısın|sana)?$").find(s)?.let { mt ->
            reminderAt(mt.groupValues[1])?.let { at ->
                return ToolCall("set_reminder", mapOf("text" to reminderText(mt.groupValues[2]), "at" to at))
            }
        }
        if (rx("^hatırlatmalarım(?:ı)?(?: oku| söyle| neler)?$|^hangi hatırlatmalar var$").matches(s)) return ToolCall("list_reminders")
        rx("^(?:(.+?) )?hatırlatma(?:yı|sını|mı)? (?:kapat|iptal et|sil|kaldır)$").find(s)?.let {
            val t = it.groupValues[1].takeIf { x -> x.isNotBlank() }
            return if (t == null) ToolCall("cancel_reminder") else ToolCall("cancel_reminder", mapOf("text" to t))
        }
        return null
    }

    /** "evim Çınar Mahallesi Gül Sokak'ta", "ev adresimi … olarak kaydet" → set_place (telefonda, soru sormadan) */
    private fun parsePlace(s: String): ToolCall? {
        val m = rx("^(?:benim )?(evimin adresi(?:ni)?|ev adresim(?:i)?|evim|ev|iş yerimin adresi(?:ni)?|iş adresim(?:i)?|iş yerim|işyerim|iş) (.+)$").find(s) ?: return null
        val key = m.groupValues[1]
        var body = m.groupValues[2]
        val explicit = rx(" olarak (?:kaydet|kaydeder misin|kayıt et|ayarla)$").containsMatchIn(body)
        body = body.replace(rx("(?: olarak)? (?:kaydet|kaydeder misin|kayıt et|ayarla)$"), "").replace(rx("'(?:da|de|ta|te)$"), "").trim()
        val looksAddress = ADDRESS_WORDS.containsMatchIn(body)
        if (!looksAddress && !(explicit && (key.contains("adres") || key == "evim" || key == "iş yerim"))) return null
        if (body.length < 4 || rx("^(?:nerede|nasıl|ne|kaç|hangi)\\b|\\b(?:hatırlat|ekle|ara|git)$").containsMatchIn(body)) return null
        body = body.replace(rx("(sokak|cadde|mahalle|bulvar)(?:ta|da|de|te)$"), "$1").replace(rx("((?:sokağ|cadde|mahalle|bulvar|site)[ıisü]+)n[dt][ae]$"), "$1")
        return ToolCall("set_place", mapOf("name" to if (key.startsWith("ev")) "ev" else "iş", "address" to body))
    }

    /** "her gün 9'da ilacımı hatırlat", "her pazartesi sabah 8'de çöpü hatırlat", "hafta içi 7'de …" */
    private fun parseRepeating(s: String): ToolCall? {
        val m = rx("^(?:bana )?(her gün|her sabah|her öğlen|her akşam|her gece|hafta içi(?: her gün)?|her (?:pazartesi|salı|çarşamba|perşembe|cuma|cumartesi|pazar)(?: günü)?) " +
            "((?:(?:sabah|öğlen|öğleden sonra|akşam|gece) )?(?:saat )?\\d{1,2}(?:[:.]\\d{2})?(?:'?(?:de|da|te|ta))?(?: buçuk(?:ta)?)?) (?:bana )?(.+?) (?:diye )?hatırlat(?:ır mısın|sana)?$").find(s) ?: return null
        val freq = m.groupValues[1]
        val period = rx("(sabah|öğlen|akşam|gece)").find(freq)?.value?.let { "$it " } ?: ""
        val (h, min) = parseClock(period + m.groupValues[2]) ?: return null
        val cal = (today().clone() as java.util.Calendar)
        val now = cal.timeInMillis
        cal.set(java.util.Calendar.HOUR_OF_DAY, h); cal.set(java.util.Calendar.MINUTE, min)
        cal.set(java.util.Calendar.SECOND, 0); cal.set(java.util.Calendar.MILLISECOND, 0)
        val weekday = WEEKDAYS.find(freq)?.groupValues?.get(1)
        val repeat = when { weekday != null -> "weekly"; freq.startsWith("hafta içi") -> "weekdays"; else -> "daily" }
        if (weekday != null) cal.add(java.util.Calendar.DAY_OF_YEAR, daysUntil(WEEKDAY_NUM.getValue(weekday)))
        while (cal.timeInMillis <= now || (repeat == "weekdays" && cal.get(java.util.Calendar.DAY_OF_WEEK) in setOf(java.util.Calendar.SATURDAY, java.util.Calendar.SUNDAY)))
            cal.add(java.util.Calendar.DAY_OF_YEAR, if (repeat == "weekly") 7 else 1)
        val at = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).format(cal.time)
        return ToolCall("set_reminder", mapOf("text" to reminderText(m.groupValues[3]), "at" to at, "repeat" to repeat))
    }

    /** "yarın sabah 9'da" → "2026-12-05T09:00". Gün verilmemiş ve saat geçmişse yarın. */
    private fun reminderAt(timePart: String): String? {
        val (h, m) = parseClock(timePart) ?: return null
        val cal = (today().clone() as java.util.Calendar)
        val now = cal.timeInMillis
        val explicitDay = when {
            rx("\\böbür gün\\b").containsMatchIn(timePart) -> 2
            rx("\\byarın\\b").containsMatchIn(timePart) -> 1
            rx("\\bbugün\\b").containsMatchIn(timePart) -> 0
            else -> null
        }
        cal.set(java.util.Calendar.HOUR_OF_DAY, h); cal.set(java.util.Calendar.MINUTE, m)
        cal.set(java.util.Calendar.SECOND, 0); cal.set(java.util.Calendar.MILLISECOND, 0)
        val hasPeriod = rx("\\b(sabah|öğlen|öğleden sonra|akşam|gece)\\b").containsMatchIn(timePart)
        if (explicitDay != null) cal.add(java.util.Calendar.DAY_OF_YEAR, explicitDay)
        else if (cal.timeInMillis <= now) {
            // "5'te çamaşırı hatırlat" öğleden sonra söylendiyse 17:00 kastedilmiştir; olmazsa yarın aynı saat
            if (!hasPeriod && h in 1..11 && cal.timeInMillis + 12 * 3_600_000L > now) cal.add(java.util.Calendar.HOUR_OF_DAY, 12)
            else cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
        }
        return java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).format(cal.time)
    }

    /** "ilacımı içmeyi" → "ilacımı içmek"; "çamaşırı" olduğu gibi */
    private fun reminderText(t: String): String =
        t.replace(rx("(mayı|meyi)$"), { m -> if (m.value == "mayı") "mak" else "mek" }).trim()

    /**
     * "cevap ver tamam aşkım", "ayşeme cevap ver geliyorum", "tamam diye cevap ver" → son mesaja yanıt.
     * Kişi söylenmeden "tamam aşkım yaz" yalnızca az önce mesaj gelmişse yanıt sayılır.
     */
    private fun parseReply(s: String): ToolCall? {
        val verbs = "(?:cevap ver|cevap yaz|cevapla|yanıt ver|yanıtla)"
        fun reply(to: String?, msg: String): ToolCall? {
            val m = msg.trim().trim(':').trim()
            if (m.isEmpty()) return null
            return ToolCall("reply_message", if (to == null) mapOf("message" to m) else mapOf("to" to to, "message" to m))
        }
        rx("^(?:(\\S+) )?$verbs:? (.+)$").find(s)?.let {
            val who = it.groupValues[1].takeIf { w -> w.isNotEmpty() && w !in setOf("ona", "şuna", "buna", "hemen", "bir") }
            return reply(who?.let { w -> stripDative(w) }, it.groupValues[2])
        }
        rx("^(.+?) diye $verbs$").find(s)?.let { return reply(null, it.groupValues[1]) }
        // Kişisiz "… yaz": sadece taze mesaj varsa ve başka bir şey (liste, not, şiir…) kastedilmiyorsa
        val m = rx("^(.+?) (?:diye )?yaz$").find(s) ?: return null
        val body = m.groupValues[1]
        if (rx("\\b(whatsapp|mesaj|sms|liste|not|şiir|mail|e-?posta|hikaye|masal|bana|kod|yazı|hatırlat|takvim)").containsMatchIn(body)) return null
        if (body.split(' ').size > 12) return null
        val senders = freshSenders()
        if (senders.isEmpty()) return null
        // İlk kelime az önce yazan kişiyse ("ayşeme tamam aşkım yaz") alıcı odur, gerisi mesaj
        val first = body.substringBefore(' ')
        val rest = body.substringAfter(' ', "")
        if (rest.isNotEmpty()) {
            val stem = stripDative(first)
            senders.firstOrNull { com.furkan.asistan.integration.MessageMatch.senderMatches(it, stem) }
                ?.let { return reply(it, rest) }
        }
        return reply(null, body)
    }

    /** "ayşeme" → "ayşem", "ahmet'e" → "ahmet", "anneye" → "anne" */
    private fun stripDative(w: String): String {
        if (w.contains('\'')) return w.substringBefore('\'')
        for (sfx in listOf("ya", "ye", "a", "e")) if (w.length > sfx.length + 2 && w.endsWith(sfx)) return w.dropLast(sfx.length)
        return w
    }

    private fun parseInfo(s: String): ToolCall? {
        // ---- hava durumu ----
        // P1-8: "fırın kaç derece olmalı" hava değil: "kaç derece" için hava bağlamı şart
        val degree = rx("\\bkaç derece").containsMatchIn(s) &&
            (rx("\\b(hava\\w*|dışarı\\w*|bugün|yarın|şu an|şimdi|bu akşam|sıcaklık\\w*)\\b").containsMatchIn(s) ||
                rx("'(?:da|de|ta|te) kaç derece").containsMatchIn(s))
        if (degree || rx("\\bhava\\b.*\\b(nasıl|durumu|olacak)|\\b(yağmur|kar) yağ(acak|ıyor)|\\bşemsiye (alayım|almalı)").containsMatchIn(s)) {
            // Tanınmayan/uzak zaman → tahmin etme (Gemini)
            if (rx("\\b(haftaya|gelecek hafta|ay sonu|önümüzdeki hafta)\\b|\\b\\d+ gün sonra").containsMatchIn(s)) return null
            val weekday = WEEKDAYS.find(s)?.groupValues?.get(1)
            val day = when {
                rx("\\böbür gün\\b|\\bertesi gün\\b").containsMatchIn(s) -> 2
                rx("\\byarın\\b").containsMatchIn(s) -> 1
                weekday != null -> daysUntil(WEEKDAY_NUM.getValue(weekday))
                rx("\\bhafta sonu\\b").containsMatchIn(s) ->
                    if (today().get(java.util.Calendar.DAY_OF_WEEK) == java.util.Calendar.SUNDAY) 0 else daysUntil(java.util.Calendar.SATURDAY)
                else -> 0
            }
            val rest = s.replace(rx("\\b(bugün|yarın|öbür gün|ertesi gün|bu akşam|şu an|şimdi|hafta sonu)\\b"), " ")
                .replace(WEEKDAYS, " ").replace(rx("\\b(günü|akşamı|sabahı)\\b"), " ")
                .replace(rx("\\s+"), " ").trim()
            val city = (rx("^(.+?)'?(?:da|de|ta|te) (?:hava|yağmur|kar|kaç)").find(rest)?.groupValues?.get(1)
                ?: rx("\\bhava (?:nasıl|durumu)(?: olacak)? (.+?)'?(?:da|de|ta|te)$").find(rest)?.groupValues?.get(1))
                ?.takeIf { !it.contains(' ') || it.split(' ').size <= 2 }
                ?.takeIf { !rx("^(ora|bura|şura|dışarı)$").matches(it) }
            val args = mutableMapOf<String, Any>("day_offset" to day)
            if (city != null) args["city"] = city
            return ToolCall("get_weather", args)
        }
        // ---- bildirim özeti ----
        if (rx("\\bbildirim\\w*\\b.*\\b(özetle|oku|neler|ne var|var mı|söyle|göster)|\\b(ne|hangi) bildirim\\w*").containsMatchIn(s))
            return ToolCall("summarize_notifications")
        // ---- güncel bilgi (web araması) ----
        if (rx("\\b(kaç kaç|maç(ı|ın)? (sonucu|skoru|ne oldu)|skor(u)?\\b|dolar kaç|euro kaç|altın (kaç|ne kadar|fiyatı)|döviz kuru)").containsMatchIn(s))
            return ToolCall("web_search", mapOf("query" to s))
        // ---- haberler ----
        if (rx("^(?:son dakika |güncel |bugünün |günün )?haberler(?:i oku|i söyle| neler)?$|^gündemde ne var$|^ne haber var$").matches(s))
            return ToolCall("get_news")
        rx("^(.+?) (?:haberleri|ile ilgili haberler)(?:ni oku|ni söyle)?$").find(s)?.let {
            return ToolCall("get_news", mapOf("topic" to it.groupValues[1]))
        }
        // ---- takvim ----
        rx("^(bugün|yarın)?(?:ki)? ?(?:takvimimde|programımda|ajandamda) ne(?:ler)? var$|^(bugün|yarın)(?:ki)? programım(?:ı oku| ne)?$|^(bugün|yarın) neler var$").find(s)?.let { m ->
            val w = m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }
            val d = com.furkan.asistan.productivity.CalendarHelper.startOfDay(if (w == "yarın") 1 else 0)
            return ToolCall("read_calendar", mapOf("date" to java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(d))))
        }
        return null
    }

    private fun parseSegment(s: String): ToolCall? {
        // P1-10: çoklu komutta liste/not/hatırlatma parçaları da anlaşılsın ("alışveriş listesine süt ekle ve feneri aç")
        parseWhole(s)?.let { return it }
        // P1-5: müzik fiiliyle biten cümlede ("sessiz gemi çal") ses/fener ayrıştırıcıları devreye girmesin
        if (MUSIC_END.containsMatchIn(s)) parseMedia(s)?.let { return it }
        parseInfo(s)?.let { return it }
        // Sıra önemli: özel kalıplar genel "X'i aç" / "X'i ara" kalıplarından önce.
        parseTime(s)?.let { return it }
        parseBattery(s)?.let { return it }
        parseFlashlight(s)?.let { return it }
        parseVolume(s)?.let { return it }
        parseBrightness(s)?.let { return it }
        parseMedia(s)?.let { return it }
        parseNavigation(s)?.let { return it }
        parseYoutube(s)?.let { return it }
        parseTimer(s)?.let { return it }
        parseAlarm(s)?.let { return it }
        parsePanel(s)?.let { return it }
        parseCall(s)?.let { return it }
        parseOpenApp(s)?.let { return it }
        return null
    }

    private fun parseTime(s: String): ToolCall? =
        // P1-2: "bugün ne yapalım / ne giysem" saat sorusu değil
        if (rx("\\bsaat kaç\\b|^bugün (?:günlerden )?ne(?:dir)?$|^bugün günlerden ne|^bugün hangi gün|\\btarih ne\\b|\\bbugünün tarihi\\b|^bugün ayın kaçı").containsMatchIn(s))
            ToolCall("get_time") else null

    private fun parseBattery(s: String): ToolCall? =
        if (rx("\\b(pil|batarya|şarj)\\w*\\b").containsMatchIn(s) &&
            rx("\\b(kaç|durum\\w*|ne kadar|yüzde)\\b").containsMatchIn(s)
        ) ToolCall("get_battery") else null

    private fun parseFlashlight(s: String): ToolCall? {
        // P1-1: "fenerbahçe" feneri açmasın: tam kelime + fiil şartı
        if (!rx("\\b(fener|feneri|fenerini|el feneri|el fenerini|flaş|flaşı|flaşını)\\b").containsMatchIn(s)) return null
        if (!rx("\\b(aç|yak|kapat|kapa|söndür)\\w*").containsMatchIn(s)) return null
        val off = rx("\\b(kapat|kapa|söndür)\\w*").containsMatchIn(s)
        return ToolCall("toggle_flashlight", mapOf("on" to !off))
    }

    private fun parseVolume(s: String): ToolCall? {
        parseMisheardVolume(s)?.let { return it }
        if (!rx("\\bses\\w*\\b").containsMatchIn(s)) return null
        if (rx("\\b(ses kayd|sesli mesaj)").containsMatchIn(s)) return null
        firstNumber(s)?.let { n ->
            if (rx("\\b(yap|ayarla|getir|seviye\\w*|yüzde)\\b").containsMatchIn(s) || s.contains("yüzde")) {
                return ToolCall("set_volume", mapOf("action" to "set", "level" to n.coerceIn(0, 100)))
            }
        }
        return when {
            rx("\\b(sessize al|sesi kapat|sesi kes|sessiz)\\w*").containsMatchIn(s) -> ToolCall("set_volume", mapOf("action" to "mute"))
            rx("\\b(sonuna kadar|son ses|en yüksek|maksimum)\\b").containsMatchIn(s) -> ToolCall("set_volume", mapOf("action" to "max"))
            rx("\\b(kıs|azalt|düşür|alçalt)\\w*").containsMatchIn(s) -> ToolCall("set_volume", mapOf("action" to "down"))
            rx("\\b(aç|yükselt|artır|arttır|yükselt)\\w*").containsMatchIn(s) -> ToolCall("set_volume", mapOf("action" to "up"))
            else -> null
        }
    }

    /**
     * Tanıyıcının "sesi 75 yap"ı yanlış duyduğu biçimler (telefonda görüldü: "okul 75 yap",
     * "kaç seviyesine 75 kat", "kesin 75 mi"). Kısa cümle + 0-100 arası sayı + ayar fiili = ses seviyesi.
     */
    private fun parseMisheardVolume(s: String): ToolCall? {
        if (rx("\\b(parlaklı|alarm|saat|dakika|saniye|zamanlayıcı|hatırlat|ara|liste|derece|kilo|lira|tl)\\w*").containsMatchIn(s)) return null
        val m = rx("^(?:(okul|kesin|kes|sesin|sesi|ses|set|es|beş|kaç|sen|seviye\\w*|(?:ses|kaç|beş|kes)\\s+seviye\\w*|medya(?: sesi\\w*)?)\\s+)?(?:yüzde\\s*)?(\\d{1,3})\\s*(?:'?[ea]|'?ya|'?ye)?\\s+(yap|kat|getir|ayarla|olsun|mi|yapar mısın|yapsana|çek|düşür|çıkar|indir)$").find(s) ?: return null
        val n = m.groupValues[2].toIntOrNull() ?: return null
        if (n > 100) return null
        // Önek yoksa ("75 yap") yine ses kabul edilir; ses en sık ayarlanan şey
        return ToolCall("set_volume", mapOf("action" to "set", "level" to n))
    }

    private fun parseBrightness(s: String): ToolCall? {
        if (!rx("\\bparlaklı\\w*").containsMatchIn(s)) return null
        val n = firstNumber(s)
        val level = when {
            n != null -> n
            rx("\\b(en yüksek|maksimum|sonuna kadar|tam)\\b").containsMatchIn(s) -> 100
            rx("\\b(en düşük|minimum)\\b").containsMatchIn(s) -> 5
            rx("\\b(artır|arttır|yükselt|aç)\\w*").containsMatchIn(s) -> 80
            rx("\\b(azalt|düşür|kıs)\\w*").containsMatchIn(s) -> 30
            else -> return null
        }
        return ToolCall("set_brightness", mapOf("level" to level.coerceIn(0, 100)))
    }

    private fun parseMedia(s: String): ToolCall? {
        val musicWord = rx("\\b(müzi\\w*|şarkı\\w*|parça\\w*|video\\w*|spotify\\w*)").containsMatchIn(s)
        return when {
            rx("\\b(sonraki|diğer|başka|farklı|sıradaki|bir sonraki)(?: bir)? (şarkı|parça|video|müzi)\\w*|\\b(şarkı|parça|müzi|video)\\w* (değiştir|geç|atla)\\w*|^(geç|atla|sonraki|sıradaki)$").containsMatchIn(s) ->
                ToolCall("media_control", mapOf("action" to "next"))
            rx("\\b(önceki|bir önceki|geçen) (şarkı|parça|video|müzi)\\w*|\\b(şarkı|parça|müzi)\\w* (başa al|geri al)\\w*|^(önceki|geri)$").containsMatchIn(s) ->
                ToolCall("media_control", mapOf("action" to "previous"))
            musicWord && rx("\\b(durdur|duraklat|kapat|kes|dondur)\\w*").containsMatchIn(s) && !s.contains("ses") ->
                ToolCall("media_control", mapOf("action" to "pause"))
            musicWord && rx("\\b(devam)\\w*").containsMatchIn(s) -> ToolCall("media_control", mapOf("action" to "play"))
            rx("^(durdur|duraklat|durdursana|bekle)$").containsMatchIn(s) -> ToolCall("media_control", mapOf("action" to "pause"))
            rx("^(başlat|devam|devam et|devam ettir|oynat|çal)$").containsMatchIn(s) -> ToolCall("media_control", mapOf("action" to "play"))
            else -> parsePlayMusic(s)
        }
    }

    /**
     * Müzik çalma: "spotify müzik başlat", "spotify'dan tarkan çal", "spotify tarkan",
     * "tarkan çal", "tarkan dinlemek istiyorum", "müziği aç".
     * "spotify" kelimesi sorgudan her zaman çıkarılır (Spotify aramasına "spotify tarkan" yazmasın diye).
     * Sadece "spotify'ı aç" uygulama açma olarak kalır (parseOpenApp).
     */
    private fun parsePlayMusic(s: String): ToolCall? {
        val spotifyRx = rx("\\bspotify(?:'?(?:dan|tan|da|ta|ı|i|u|yı|yi|e|a|ye|ya))?(?: uygulaması\\w*)?\\b")
        if (s.contains("youtube")) return null
        val hadSpotify = spotifyRx.containsMatchIn(s)
        var rest = s.replace(spotifyRx, " ")
            .replace(rx("\\b(lütfen|bana|bir|biraz|hadi|şimdi)\\b"), " ")
            .replace(rx("\\s+"), " ").trim()
        if (hadSpotify && rx("^(aç|açar mısın|açsana|başlat)$").matches(rest)) return null // "spotify'ı aç" → open_app
        val verbRx = rx("\\s*\\b(çal|çalar mısın|çalsana|çalabilir misin|dinlet|dinlemek istiyorum|aç|açar mısın|açsana|başlat|oynat)$")
        val hasVerb = verbRx.containsMatchIn(rest)
        if (!hadSpotify && !hasVerb) return null
        rest = rest.replace(verbRx, "").trim()
        // Fiil "aç/başlat" ise ve Spotify/müzik kelimesi yoksa bu müzik komutu değil ("kamerayı aç")
        val genericMusic = rx("^(müzi(k|ğ)\\w*|şarkı\\w*|bir şey|birşey|bişey|şey)?$").matches(rest)
        if (genericMusic) {
            if (!hadSpotify && !rx("^(müzi(k|ğ)\\w*|şarkı\\w*)$").matches(rest)) return null
            return ToolCall("play_music")
        }
        val isOpenVerb = rx("\\b(aç|açar mısın|açsana|başlat|oynat)$").containsMatchIn(s)
        // "tarkan şarkısı aç", "sezen aksu şarkılarını aç": şarkı/albüm kelimesi varsa "aç" da müzik demektir
        val namesSong = rx("\\s(şarkısını|şarkılarını|şarkıları|şarkısı|şarkı|müziğini|müziği|albümünü|albümü|parçasını|parçası)$").containsMatchIn(rest)
        if (!hadSpotify && isOpenVerb && !namesSong) return null
        val query = rest
            .replace(rx("\\s+(şarkısını|şarkılarını|şarkıları|şarkısı|şarkı|müziğini|müziği|müzik|albümünü|parçasını)$"), "")
            .replace(rx("^(şarkı|müzik)\\s+"), "")
            .trim()
        if (query.isBlank()) return ToolCall("play_music")
        return ToolCall("play_music", mapOf("query" to query))
    }

    private fun parseNavigation(s: String): ToolCall? {
        rx("^(eve|evime|işe|işyerine|iş yerine|ofise) (git|gidelim|götür|yol tarifi\\w*)").find(s)?.let {
            return ToolCall("start_navigation", mapOf("destination" to it.groupValues[1]))
        }
        val m = rx("^(.+?) (?:için )?(?:navigasyon\\w* (?:aç|başlat)|yol tarifi\\w*(?: al| ver| aç)?|nasıl giderim)$").find(s) ?: return null
        return ToolCall("start_navigation", mapOf("destination" to TurkishText.stripCaseSuffix(m.groupValues[1])))
    }

    private fun parseYoutube(s: String): ToolCall? {
        // "youtube'da X ara", "youtube X", "X youtube'da aç", "X youtube"
        val m = rx("^youtube(?:'?(?:da|ta|dan|tan))? (.+?)(?: (?:ara|aç|bul|çal|oynat|izle|izlet))?$").find(s)
            ?: rx("^(.+?) youtube(?:'?(?:da|ta|dan|tan))?(?: (?:ara|aç|bul|çal|oynat|izle|izlet|videosu|videosunu aç))?$").find(s)
            ?: return null
        val q = m.groupValues[1].removeSuffix(" videosunu").removeSuffix(" videosu").trim()
        if (q.isBlank() || q == "aç") return null
        return ToolCall("search_youtube", mapOf("query" to q))
    }

    /** "kapat / sil / iptal / durdur / kaldır / sustur" → kurmak değil, iptal etmek istiyor */
    private fun isCancel(s: String) =
        rx("\\b(kapat|kapa|sil|iptal|durdur|kaldır|sustur|vazgeç)\\w*").containsMatchIn(s)

    private fun parseTimer(s: String): ToolCall? {
        if (rx("\\b(zamanlayıcı|sayaç|geri sayım)\\w*").containsMatchIn(s) && isCancel(s)) return ToolCall("cancel_timer")
        val explicit = rx("\\b(zamanlayıcı|sayaç|geri sayım|kronometre)\\w*").containsMatchIn(s)
        val durationOnly = !s.contains("alarm") && rx("\\d+\\s*(dakika|saniye)\\w*\\s*(kur|başlat|ayarla|tut|say)").containsMatchIn(s)
        if (!explicit && !durationOnly) return null
        val seconds = parseDurationSeconds(s) ?: return null
        return ToolCall("start_timer", mapOf("seconds" to seconds))
    }

    private fun parseRelativeAlarm(s: String): ToolCall? {
        if (isCancel(s)) return null
        val m = rx("^(?:beni |bana )?((?:\\d{1,2} saat )?(?:\\d{1,3} dakika )?)(?:sonra|sonraya|sonrası için) (?:beni |bana |bir )*(?:uyandır|uyandırır mısın|alarm (?:kur|kurar mısın|ayarla|ekle))$").find(s) ?: return null
        val sec = parseDurationSeconds(m.groupValues[1]) ?: return null
        return ToolCall("set_alarm", mapOf("in_minutes" to sec / 60))
    }

    private fun parseAlarm(s: String): ToolCall? {
        // Çalan alarm: "alarmı ertele", "10 dakika ertele", "5 dakika daha"
        rx("^(?:alarmı )?(?:bana )?(?:(\\d{1,3}) dakika )?(?:sonraya )?(?:ertele|erteler misin)$|^(?:alarmı )?(\\d{1,3}) dakika daha(?: uyuyayım| uyuyacağım| ver)?$").find(s)?.let {
            val n = (it.groupValues[1].ifEmpty { it.groupValues[2] }).toIntOrNull()
            return if (n == null) ToolCall("snooze_alarm") else ToolCall("snooze_alarm", mapOf("minutes" to n))
        }
        if (!rx("\\b(alarm|uyandır)\\w*").containsMatchIn(s)) return null
        if (rx("^(?:kurulu )?alarmlar(?:ım|ımı|ı)?(?: oku| söyle| neler)?$|^hangi alarmlar(?:ım)? (?:var|kurulu)$|^(?:kurulu )?alarm(?:ım)? var mı$|^alarm(?:ım)? kaçta$").matches(s)) return ToolCall("show_alarms")
        if (rx("\\balarmlar\\w*|\\balarm listesi").containsMatchIn(s) && rx("\\b(göster|aç|listele|neler)\\w*").containsMatchIn(s) && !isCancel(s))
            return ToolCall("show_alarms")
        // "20 dakika sonra beni uyandır", "1 saat 30 dakika sonraya alarm kur"
        if (rx("\\b\\d+ (?:saat|dakika)\\w* (?:sonra|içinde)").containsMatchIn(s)) {
            return parseRelativeAlarm(s)
        }
        if (isCancel(s)) {
            if (rx("\\b(bütün|tüm|hepsini|tümünü)\\b").containsMatchIn(s)) return ToolCall("cancel_alarm", mapOf("all" to true))
            // Gün söylendi ama saat yok: hangisi olduğu belirsiz, sıradakini kapatma
            if (parseClock(s) == null && WEEKDAYS.containsMatchIn(s)) return null
            val clock = parseClock(s)
            // Sayı var ama saat anlaşılmadıysa sıradaki alarmı kapatma (yanlış alarm)
            if (clock == null && rx("\\d").containsMatchIn(s)) return null
            return if (clock == null) ToolCall("cancel_alarm")
            else ToolCall("cancel_alarm", mapOf("hour" to clock.first, "minute" to clock.second))
        }
        val (h, m) = parseClock(s) ?: return null
        val args = mutableMapOf<String, Any>("hour" to h, "minute" to m)
        val weekday = WEEKDAYS.find(s)?.groupValues?.get(1)?.let { EN_DAYS.getValue(it) }
        when {
            rx("\\bhafta içi\\b|\\biş günleri\\b").containsMatchIn(s) -> args["repeat"] = "weekdays"
            rx("\\bhafta son(?:u|ları)\\b").containsMatchIn(s) -> args["repeat"] = "weekend"
            // Birden çok gün ("pazartesi ve çarşamba"): burada karışır, yapay zekâ ayrı ayrı kursun
            weekday != null && WEEKDAYS.findAll(s).count() > 1 -> return null
            weekday != null -> { args["day"] = weekday; if (rx("\\bher (?:hafta )?(?:pazar|salı|çarşamba|perşembe|cuma)|(?:leri|ları)\\b").containsMatchIn(s)) args["repeat"] = "weekly" }
            rx("\\bher (?:gün|sabah|akşam|gece|öğlen)\\b").containsMatchIn(s) -> args["repeat"] = "daily"
            rx("\\böbür gün\\b").containsMatchIn(s) ->
                args["day"] = EN_DAYS.entries.first { WEEKDAY_NUM[it.key] == (today().get(java.util.Calendar.DAY_OF_WEEK) + 1) % 7 + 1 }.value
            rx("\\byarın\\b").containsMatchIn(s) -> args["day"] = "tomorrow"
        }
        return ToolCall("set_alarm", args)
    }

    private fun parsePanel(s: String): ToolCall? {
        val panel = when {
            rx("\\b(wifi|wi fi|kablosuz)\\w*").containsMatchIn(s) -> "wifi"
            rx("\\bbluetooth\\w*").containsMatchIn(s) -> "bluetooth"
            rx("\\b(mobil veri|internet ayar)\\w*").containsMatchIn(s) -> "internet"
            else -> return null
        }
        return ToolCall("open_settings_panel", mapOf("panel" to panel))
    }

    private fun parseCall(s: String): ToolCall? {
        val m = rx("^(.+?)\\s+(ara|arar mısın|arayın|arasana|ile görüşme başlat)$").find(s) ?: return null
        val raw = m.groupValues[1]
        // "youtube'da ... ara" bir aramadır, telefon araması değil
        if (rx("'(da|de|ta|te)\\b|\\b(youtube|google|internette|spotify)\\b").containsMatchIn(raw)) return null
        val name = TurkishText.stripCaseSuffix(raw.removePrefix("telefonla ").removeSuffix(" telefonla"))
        if (name.isBlank()) return null
        return ToolCall("call_contact", mapOf("contact_name" to name))
    }

    private fun parseOpenApp(s: String): ToolCall? {
        val m = rx("^(.+?)\\s+(uygulamasını\\s+)?(aç|açar mısın|açsana|başlat)$").find(s) ?: return null
        val name = TurkishText.stripCaseSuffix(m.groupValues[1].removeSuffix(" uygulaması"))
        if (name.isBlank()) return null
        return ToolCall("open_app", mapOf("app_name" to name))
    }

    // ---- yardımcılar ----

    private fun firstNumber(s: String): Int? = rx("\\d+").find(s)?.value?.toIntOrNull()

    /** "5 dakika", "1 saat 30 dakika", "45 saniye", "yarım saat" (normalize sonrası "30 dakika") */
    internal fun parseDurationSeconds(s: String): Int? {
        var total = 0
        rx("(\\d+)\\s*saat").findAll(s).forEach { total += it.groupValues[1].toInt() * 3600 }
        rx("(\\d+)\\s*dakika").findAll(s).forEach { total += it.groupValues[1].toInt() * 60 }
        rx("(\\d+)\\s*saniye").findAll(s).forEach { total += it.groupValues[1].toInt() }
        rx("(\\d+)\\s*buçuk\\s*saat").findAll(s).forEach { total += it.groupValues[1].toInt() * 3600 + 1800 }
        rx("(\\d+)\\s*buçuk\\s*dakika").findAll(s).forEach { total += it.groupValues[1].toInt() * 60 + 30 }
        return total.takeIf { it > 0 }
    }

    /**
     * "7:30", "7.30", "saat 7", "yedide" (→"7de"), "7 buçukta", "akşam 8de",
     * P1-3: "7 30'da", "7'yi çeyrek geçe", "7'ye çeyrek var", "7'yi 10 geçe", "7'ye 10 var", "gece 12'de" (→00:00).
     * Saat ifadesi dışında açıklanmamış bir sayı kalırsa ("7'den 8'e") null: yanlış tahmin gecikmeden kötüdür.
     */
    internal fun parseClock(s: String): Pair<Int, Int>? {
        val t = s.replace(rx("\\b\\d+\\s*(dakika|saniye)\\w*"), " ").replace(rx("\\s+"), " ").trim()
        var h: Int
        var m = 0
        val used: Int
        val colon = rx("(?<!\\d)(\\d{1,2})[:.](\\d{2})(?!\\d)").find(t)
        val quarterPast = rx("(?<!\\d)(\\d{1,2})'?(?:yi|yı|u|ü|i|ı)? çeyrek geçe").find(t)
        val quarterTo = rx("(?<!\\d)(\\d{1,2})'?(?:ye|ya|e|a) çeyrek var").find(t)
        val minPast = rx("(?<!\\d)(\\d{1,2})'?(?:yi|yı|u|ü|i|ı)? (\\d{1,2}) geçe").find(t)
        val minTo = rx("(?<!\\d)(\\d{1,2})'?(?:ye|ya|e|a) (\\d{1,2}) var").find(t)
        val spaced = rx("(?<!\\d)(\\d{1,2}) (\\d{2})(?:'?(?:de|da|te|ta))?(?!\\d)").find(t)
        when {
            colon != null -> { h = colon.groupValues[1].toInt(); m = colon.groupValues[2].toInt(); used = 2 }
            quarterPast != null -> { h = quarterPast.groupValues[1].toInt(); m = 15; used = 1 }
            quarterTo != null -> { h = quarterTo.groupValues[1].toInt() - 1; m = 45; used = 1 }
            minPast != null -> { h = minPast.groupValues[1].toInt(); m = minPast.groupValues[2].toInt(); used = 2 }
            minTo != null -> {
                val before = minTo.groupValues[2].toInt()
                if (before !in 1..59) return null
                h = minTo.groupValues[1].toInt() - 1; m = 60 - before; used = 2
            }
            spaced != null -> { h = spaced.groupValues[1].toInt(); m = spaced.groupValues[2].toInt(); used = 2 }
            else -> {
                val hm = rx("\\b(?:saat\\s+)?(\\d{1,2})(?:'?(?:de|da|te|ta|e|a|ye|ya))?(?:\\s+buçuk(?:ta)?)?\\b").find(t) ?: return null
                h = hm.groupValues[1].toInt()
                if (hm.value.contains("buçuk")) m = 30
                used = 1
            }
        }
        if (h < 0) h += 24
        if (rx("\\d+").findAll(t).count() != used) return null
        val night = rx("\\bgece\\b").containsMatchIn(s)
        val evening = rx("\\b(akşam|öğleden sonra)\\b").containsMatchIn(s)
        val noon = rx("\\böğlen\\b").containsMatchIn(s)
        when {
            night && h == 12 -> h = 0
            night && h in 5..11 -> h += 12
            evening && h in 1..11 -> h += 12
            noon && h in 1..5 -> h += 12
        }
        if (h !in 0..23 || m !in 0..59) return null
        return h to m
    }

    /** Bugünden haftanın verilen gününe kaç gün (0..6). */
    private fun daysUntil(calendarDay: Int): Int =
        (calendarDay - today().get(java.util.Calendar.DAY_OF_WEEK) + 7) % 7

    companion object {
        private val WEEKDAYS = rx("\\b(pazartesi|salı|çarşamba|perşembe|cumartesi|cuma|pazar)\\w*")
        private val WEEKDAY_NUM = mapOf(
            "pazartesi" to java.util.Calendar.MONDAY, "salı" to java.util.Calendar.TUESDAY,
            "çarşamba" to java.util.Calendar.WEDNESDAY, "perşembe" to java.util.Calendar.THURSDAY,
            "cuma" to java.util.Calendar.FRIDAY, "cumartesi" to java.util.Calendar.SATURDAY, "pazar" to java.util.Calendar.SUNDAY,
        )
        private val EN_DAYS = mapOf("pazartesi" to "monday", "salı" to "tuesday", "çarşamba" to "wednesday", "perşembe" to "thursday",
            "cuma" to "friday", "cumartesi" to "saturday", "pazar" to "sunday")
        private val ADDRESS_WORDS = rx("\\b(?:mah(?:alle\\w*)?|sok(?:ak\\w*|ağ\\w*)?|cad(?:de\\w*)?|bulvar\\w*|apartman\\w*|apt|sitesi\\w*|blok\\w*|no|numara)\\b")
        private val MUSIC_END = rx("\\b(çal|çalar mısın|çalsana|çalabilir misin|dinlet|oynat|dinlemek istiyorum)$")
        private val MULTI_CALL = rx("^(.+?) ve (.+?) (?:ara|arar mısın|arayın|arasana)$")

        /** Zaman/koşul bildiren ifadeler: "yemekten sonra", "10 dakika sonra", "eve gelince", "çıkmadan önce", "yarın", "saat 5'te" */
        private val TEMPORAL = rx(
            "\\b\\d+ (?:dakika|saat|saniye|gün)\\w* (?:sonra|içinde)\\b|\\b\\w+(?:dan|den|tan|ten) sonra\\b|" +
                "\\b\\w{2,}(?:ınca|ince|unca|ünce)\\b|\\b\\w+(?:dan|den|tan|ten|madan|meden) önce\\b|" +
                "\\b(?:yarın|akşam|sabah|gece|öğlen|öğleden sonra|haftaya)\\b|\\bsaat \\d"
        )
        /** Zaman bilgisini kendisi kullanan komutlar (alarm, hatırlatma, hava, takvim…) bu korumadan muaf. */
        private val TIME_AWARE = rx("\\b(?:alarm|uyandır|hatırlat|zamanlayıcı|sayaç|geri sayım|hava|yağmur|kar yağ|derece|takvim|program|ajanda|haber|not al|not et)\\w*")
        private val FILLER = rx("^(?:(?:lütfen|hadi|haydi|bir de|şimdi|hemen|tamam|evet|bakalım|çabuk)\\s*)+$")

        /** P0-2: Cümle ileri bir zamana/koşula bağlı bir eylem mi? (O zaman yerelde hiçbir şey çalıştırılmaz.) */
        fun isDeferred(normalized: String): Boolean =
            TEMPORAL.containsMatchIn(normalized) && !TIME_AWARE.containsMatchIn(normalized)

        /**
         * P0-2: Kısmi anlaşılan komut çalıştırılabilir mi? Anlaşılmayan parçaların hepsi dolgu kelimesiyse ("lütfen") evet;
         * değilse hayır (anlamadığımız kısım "yemekten sonra" gibi bir koşul olabilir).
         */
        fun shouldRunPartial(r: Result): Boolean =
            r.calls.isNotEmpty() && r.unmatched.all { FILLER.matches(it.trim()) }
    }
}

/** Türkçe metin normalleştirme. */
object TurkishText {
    private val tr = Locale.forLanguageTag("tr-TR")

    private val units = mapOf(
        "sıfır" to 0, "bir" to 1, "iki" to 2, "üç" to 3, "dört" to 4, "beş" to 5,
        "altı" to 6, "yedi" to 7, "sekiz" to 8, "dokuz" to 9,
    )
    private val tens = mapOf(
        "on" to 10, "yirmi" to 20, "otuz" to 30, "kırk" to 40, "elli" to 50,
        "altmış" to 60, "yetmiş" to 70, "seksen" to 80, "doksan" to 90, "yüz" to 100,
    )
    // "yedide" → "7de", "beşte" → "5te", "onda" → "10da"
    // "yüzde", "ona", "bire" gibi sayı olmayan kelimeleri yakalamamak için bazı kökler hariç
    private val suffixed = rx("^(${(units.keys - "bir" + tens.keys - "yüz" - "on").joinToString("|")}|on(?=da))(de|da|te|ta|e|a|ye|ya)$")

    fun normalize(input: String): String {
        var s = input.lowercase(tr)
            .replace('’', '\'')
            .replace(rx("[!?\"“”…]"), " ")
            .replace(rx("(?<!\\d)\\.(?!\\d)"), " ")
            .replace("yarım saat", "30 dakika")
            .replace(rx("\\s+"), " ")
            .trim()
        s = fixBrandWords(s)
        s = wordsToDigits(s)
        s = s.replace(rx("%\\s*(\\d+)"), "yüzde $1")
        return s
    }

    // ---- yazım/telaffuz hatası düzeltme ----

    /** Doğru yazım → bilinen yanlış/fonetik yazımlar (Levenshtein'in yakalayamadıkları). */
    private val BRANDS = mapOf(
        "spotify" to listOf("spotifay", "sipotifay", "ispotify", "ıspotifay", "spotifai", "spodify", "spotfy", "spotyfy"),
        "youtube" to listOf("yutub", "yutup", "yutüp", "yutüb", "yotube", "youtub", "yu tub", "you tube"),
        "whatsapp" to listOf("vatsap", "vatsapp", "vatsab", "watsap", "whatsap", "wotsap", "vatsapp"),
        "instagram" to listOf("insta", "instegram", "ınstagram"),
        "telegram" to listOf("telegıram"),
        "netflix" to listOf("netfliks", "netflik"),
        "facebook" to listOf("feysbuk", "fesbuk", "facebok"),
    )
    private val BRAND_SUFFIXES = listOf(
        "", "dan", "den", "tan", "ten", "da", "de", "ta", "te", "ı", "i", "u", "ü", "yı", "yi", "yu", "yü",
        "a", "e", "ya", "ye", "nın", "nin", "un", "ün", "ın", "in", "la", "le", "yla", "yle", "ta", "u",
    )

    /** "spotfy'dan", "spotyfydan", "yutupta" → "spotify'dan", "spotify'dan", "youtube'ta" */
    internal fun fixBrandWords(input: String): String {
        var s = input
        // Çok kelimeli fonetik yazımlar
        for ((canon, alts) in BRANDS) for (a in alts) if (a.contains(' ')) s = s.replace(a, canon)
        return s.split(' ').joinToString(" ") { token -> fixToken(token) }
    }

    private fun fixToken(token: String): String {
        if (token.length < 4) return token
        val (base, apoSuffix) = if (token.contains('\'')) token.substringBefore('\'') to token.substringAfter('\'') else token to null
        for ((canon, alts) in BRANDS) {
            if (base == canon) return token
            // Kesme işaretsiz ek: "spotyfydan" → kök + ek dene
            val cuts = if (apoSuffix != null) listOf(base to apoSuffix) else BRAND_SUFFIXES
                .filter { base.length > it.length && base.endsWith(it) }
                .map { base.dropLast(it.length) to it }
            for ((stem, sfx) in cuts) {
                val fs = foldForMatch(stem)
                val hit = fs == canon || alts.any { foldForMatch(it) == fs } ||
                    (canon.length >= 7 && fs.length >= 5 && fs[0] == canon[0] && levenshtein(fs, canon) <= 2) ||
                    (canon.length in 5..6 && fs.length >= 4 && fs[0] == canon[0] && levenshtein(fs, canon) <= 1)
                if (hit) return if (sfx.isEmpty()) canon else "$canon'$sfx"
            }
        }
        return token
    }

    fun levenshtein(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]; dp[0] = i
            for (j in 1..b.length) {
                val tmp = dp[j]
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return dp[b.length]
    }

    private fun wordsToDigits(s: String): String {
        val tokens = s.split(' ')
        val out = mutableListOf<String>()
        var i = 0
        while (i < tokens.size) {
            val t = tokens[i]
            val sfx = suffixed.matchEntire(t)
            when {
                // "bir" tek başına çoğunlukla sayı değil ("bir şarkı aç"); sadece süre/saat bağlamında çevir
                t == "bir" && tokens.getOrNull(i + 1)?.let { it.startsWith("dakika") || it.startsWith("saat") || it.startsWith("saniye") || it == "buçuk" } != true -> out += t
                tens.containsKey(t) -> {
                    var v = tens.getValue(t)
                    val next = tokens.getOrNull(i + 1)
                    if (next != null && units.containsKey(next) && units.getValue(next) > 0) { v += units.getValue(next); i++ }
                    else if (next != null && suffixed.matchEntire(next)?.groupValues?.get(1)?.let { units.containsKey(it) } == true) {
                        val g = suffixed.matchEntire(next)!!.groupValues
                        out += "${v + units.getValue(g[1])}${g[2]}"; i += 2; continue
                    }
                    out += v.toString()
                }
                units.containsKey(t) -> out += units.getValue(t).toString()
                sfx != null -> {
                    val w = sfx.groupValues[1]
                    out += "${units[w] ?: tens.getValue(w)}${sfx.groupValues[2]}"
                }
                else -> out += t
            }
            i++
        }
        return out.joinToString(" ")
    }

    /** "ahmet'i" → "ahmet", "kamerayı" → "kamera", "annemi" → "annem" (en iyi tahmin) */
    fun stripCaseSuffix(word: String): String {
        val w = word.trim()
        if (w.contains('\'')) return w.substringBeforeLast('\'').trim()
        val suffixes = listOf("yı", "yi", "yu", "yü", "nı", "ni", "nu", "nü", "ı", "i", "u", "ü")
        val last = w.substringAfterLast(' ')
        val head = w.substringBeforeLast(' ', "")
        for (sfx in suffixes) {
            if (last.length > sfx.length + 2 && last.endsWith(sfx)) {
                val stem = last.dropLast(sfx.length)
                return (if (head.isEmpty()) stem else "$head $stem")
            }
        }
        return w
    }

    /** Eşleştirme için sadeleştir: "Şule Öz 🧡" → "sule oz". Rehberdeki her ad için çağrılır; bu yüzden kalıpsız ve hızlı. */
    fun foldForMatch(s: String): String {
        val l = s.lowercase(tr)
        val b = StringBuilder(l.length)
        for (ch in l) when (ch) {
            'ı', 'î' -> b.append('i')
            'ğ' -> b.append('g')
            'ü', 'û' -> b.append('u')
            'ş' -> b.append('s')
            'ö' -> b.append('o')
            'ç' -> b.append('c')
            'â' -> b.append('a')
            in 'a'..'z', in '0'..'9', ' ' -> b.append(ch)
            else -> {}
        }
        return b.trim().toString()
    }
}
