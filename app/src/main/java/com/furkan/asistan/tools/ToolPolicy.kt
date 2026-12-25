package com.furkan.asistan.tools

/** Araç çağrısının kaynağı: kullanıcının kendi cümlesi (yerel ayrıştırıcı) ya da Gemini. */
enum class Origin { LOCAL, GEMINI }

/**
 * Onay politikası (REVIEW P0-6). Android'e bağlı değil; birim testle doğrulanır.
 *
 * Güvenilmeyen metin (okunan mesajlar, haber başlıkları) Gemini bağlamına girebilir. Bu yüzden:
 * - RiskLevel.CONFIRM araçlar her zaman onaylıdır (değişmedi).
 * - Gemini'nin istediği, kalıcı durumu değiştiren araçlar (hafıza, rutin, takma ad, yer, liste silme, takvim) onaylıdır.
 * - Bu turda ya da yakın geçmişte mesaj/haber okunduysa ("tainted"), Gemini'nin istediği salt-okuma olmayan her araç onaylıdır.
 */
object ToolPolicy {

    val READ_ONLY: Set<String> = setOf(
        "read_messages", "get_news", "get_weather", "read_list", "read_notes", "read_calendar",
        "list_memory", "list_reminders", "get_battery", "get_time", "show_alarms", "web_search", "summarize_notifications",
    )

    val PERSISTENT: Set<String> = setOf(
        "remember_fact", "forget_fact", "create_routine", "delete_routine", "set_contact_alias",
        "set_place", "remove_from_list", "add_calendar_event", "clear_list",
    )

    /** Karar 4: kullanıcı kendisi söylese de onay sorulanlar (veri siler). */
    val ALWAYS_CONFIRM: Set<String> = setOf("forget_fact", "delete_routine")

    /** Çıktısı dışarıdan gelen (güvenilmeyen) metin içeren araçlar. */
    val TAINT_SOURCES: Set<String> = setOf("read_messages", "get_news", "web_search", "summarize_notifications")

    fun needsConfirmation(name: String, isConfirmTool: Boolean, origin: Origin, tainted: Boolean): Boolean =
        isConfirmTool ||
            name in ALWAYS_CONFIRM ||
            (origin == Origin.GEMINI && name in PERSISTENT) ||
            (origin == Origin.GEMINI && tainted && name !in READ_ONLY)

    /** Onay sorusu (CONFIRM olmayan ama politika gereği onay istenen araçlar için). */
    fun describe(call: ToolCall, fallbackLabel: String? = null): String {
        fun a(k: String) = call.args[k]?.toString()?.trim().orEmpty()
        return when (call.name) {
            "remember_fact" -> "Şunu hafızama kaydedeyim mi: \"${a("fact")}\"?"
            "forget_fact" -> "\"${a("topic")}\" ile ilgili kayıtlı bilgileri sileyim mi?"
            "create_routine" -> "\"${a("trigger")}\" dediğinde şunları yapacak bir rutin kurayım mı: ${a("steps").replace(";", ",")}?"
            "delete_routine" -> "\"${a("trigger")}\" rutinini sileyim mi?"
            "set_contact_alias" -> "\"${a("alias")}\" takma adını ${a("contact_name")} kişisine bağlayayım mı?"
            "set_place" -> "${a("name")} yerini \"${a("address")}\" adresi olarak kaydedeyim mi?"
            "remove_from_list" -> "${a("item")} öğesini ${a("list").ifEmpty { "alışveriş" }} listesinden sileyim mi?"
            "add_calendar_event" -> "Takvime \"${a("title")}\" etkinliğini ${a("start")} için ekleyeyim mi?"
            "call_contact" -> "${a("contact_name")} kişisini arayayım mı?"
            "open_app" -> "${a("app_name")} uygulamasını açayım mı?"
            "set_reminder" -> "\"${a("text")}\" hatırlatmasını kurayım mı?"
            "add_to_list" -> "${a("items")} öğelerini ${a("list").ifEmpty { "alışveriş" }} listesine ekleyeyim mi?"
            else -> "Okunan içerikten sonra bir işlem istendi: ${fallbackLabel ?: call.name}. Yapayım mı?"
        }
    }
}

/** P2-1: loglarda mesaj içeriği/alıcı görünmesin. */
object LogMask {
    private val MESSAGE_TOOLS = setOf("send_whatsapp_message", "reply_message")
    /** Çıktısında kişi adı/mesaj geçen araçlar */
    private val PRIVATE_RESULTS = MESSAGE_TOOLS + setOf("read_messages", "summarize_notifications", "list_memory", "read_calendar", "call_contact")

    fun args(call: ToolCall): String =
        if (call.name in MESSAGE_TOOLS) call.args.mapValues { (k, v) -> if (k == "message") "<${v?.toString()?.length ?: 0} karakter>" else "***" }.toString()
        else call.args.toString()

    fun result(toolName: String, message: String): String =
        if (toolName in PRIVATE_RESULTS) "<${message.length} karakter>" else message
}
