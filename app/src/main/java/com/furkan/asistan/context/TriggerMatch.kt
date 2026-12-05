package com.furkan.asistan.context

import com.furkan.asistan.nlu.TurkishText

/** Olay rutinleri: rutinin tetik cümlesinden olay türünü çıkarır. Android'e bağlı değil (birim testli). */
object TriggerMatch {
    enum class Event(val label: String) { HEADSET("kulaklık takıldı"), CHARGER("şarja takıldı"), CAR("arabaya binildi") }

    fun eventFor(trigger: String): Event? {
        val t = TurkishText.normalize(trigger)
        return when {
            Regex("kulaklı[kğ]").containsMatchIn(t) && Regex("tak|bağla|tâk|giy").containsMatchIn(t) -> Event.HEADSET
            Regex("(^|\\s)şarj").containsMatchIn(t) && Regex("tak|bağla|koy").containsMatchIn(t) -> Event.CHARGER
            Regex("\\b(arabaya|araca|arabada|arabaya bin\\w*|araba(ya)? bağlan\\w*|android auto)").containsMatchIn(t) -> Event.CAR
            else -> null
        }
    }

    /** Bu olaya bağlı ilk rutinin tetik cümlesi */
    fun routineKeyFor(event: Event, triggers: Collection<String>): String? = triggers.firstOrNull { eventFor(it) == event }
}
