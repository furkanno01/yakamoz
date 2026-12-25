package com.furkan.asistan.tools

/**
 * Hız: yapay zekâ tek bir iş yaptırdıysa ("Fener açıldı.") sonucu cümleye çevirtmek için ikinci kez internete
 * gidilmez; aracın kendi mesajı doğrudan söylenir. Çok adımlı isteklerde (ve, sonra, virgül) model devam eder.
 * Android'e bağlı değil (birim testli).
 */
object DirectReply {
    private val ACTIONS = setOf(
        "set_volume", "toggle_flashlight", "set_brightness", "set_alarm", "start_timer", "cancel_alarm", "show_alarms", "cancel_timer", "snooze_alarm",
        "open_app", "call_contact", "media_control", "play_music", "search_youtube", "start_navigation", "set_reminder", "cancel_reminder",
        "add_to_list", "remove_from_list", "add_note", "open_settings_panel", "undo_last", "web_search", "get_news",
    )
    private val MULTI = Regex("(?:^|\\s)(ve|sonra|ardından|ayrıca|hem|bir de|eğer|ama)(?:\\s|$)|[,;]")

    fun text(userText: String, executed: List<Pair<String, ToolResult>>): String? {
        if (executed.isEmpty() || executed.any { it.first !in ACTIONS }) return null
        // Bulunamayan ad için model başka bir yol deneyebilir
        if (executed.any { !it.second.success && (executed.size > 1 || it.second.code == ToolResult.Code.NOT_FOUND) }) return null
        if (MULTI.containsMatchIn(userText.lowercase(java.util.Locale.forLanguageTag("tr-TR")))) return null
        return executed.joinToString(" ") { it.second.message }.takeIf { it.isNotBlank() }
    }

    /** Bu işlerden sonra ses başka uygulamadadır (müzik, arama, navigasyon): mikrofon yeniden açılmaz. */
    fun handsOff(call: ToolCall): Boolean = when (call.name) {
        "call_contact", "play_music", "start_navigation", "open_app", "search_youtube", "open_settings_panel" -> true
        "media_control" -> call.args["action"]?.toString() != "pause"
        else -> false
    }
}
