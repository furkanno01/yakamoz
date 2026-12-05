package com.furkan.asistan.integration

/** Bildirim özeti metni. Android'e bağlı değil (birim testli). Mesaj gövdeleri okunmaz; mesajlaşmada sadece gönderen adları. */
object NotificationSummary {
    data class Item(val app: String, val title: String, val isMessaging: Boolean)

    fun build(items: List<Item>): String {
        if (items.isEmpty()) return "Bekleyen bildirimin yok."
        val byApp = items.groupBy { it.app }.entries.sortedByDescending { it.value.size }
        val parts = byApp.take(5).map { (app, list) ->
            val titles = list.map { it.title }.filter { it.isNotBlank() }.distinct()
            if (list.first().isMessaging) {
                val who = titles.take(3).joinToString(", ")
                if (who.isEmpty()) "$app'ta ${list.size} mesaj" else "$app'ta ${list.size} mesaj ($who)"
            } else {
                val t = titles.firstOrNull()?.take(60)
                if (list.size == 1 && t != null) "$app: $t" else "$app'tan ${list.size} bildirim" + (t?.let { ", sonuncusu: $it" } ?: "")
            }
        }
        val rest = byApp.drop(5).sumOf { it.value.size }
        return "${items.size} bildirimin var. " + parts.joinToString("; ") + (if (rest > 0) "; ve $rest bildirim daha." else ".")
    }
}
