package com.furkan.asistan.alarm

import java.util.Calendar

/**
 * Alarm zamanı hesapları. Android'e bağlı değil (birim testli). Yerel saatle çalışır; yaz/kış saati ve saat dilimi
 * değişince yeniden hesaplanır.
 * days: Calendar.DAY_OF_WEEK bit maskesi (Pazar = bit 1 … Cumartesi = bit 7). 0 = tek seferlik.
 */
object AlarmTime {
    fun bit(dayOfWeek: Int) = 1 shl dayOfWeek
    val WEEKDAYS = (Calendar.MONDAY..Calendar.FRIDAY).fold(0) { m, d -> m or bit(d) }
    val WEEKEND = bit(Calendar.SATURDAY) or bit(Calendar.SUNDAY)
    val EVERY_DAY = WEEKDAYS or WEEKEND

    private val EN = mapOf("sunday" to 1, "monday" to 2, "tuesday" to 3, "wednesday" to 4, "thursday" to 5, "friday" to 6, "saturday" to 7)
    private val TR = listOf("", "pazar", "pazartesi", "salı", "çarşamba", "perşembe", "cuma", "cumartesi")
    private val SHORT = listOf("", "Paz", "Pzt", "Sal", "Çar", "Per", "Cum", "Cmt")
    /** Pazartesi'den başlayan sıra */
    val ORDER = listOf(2, 3, 4, 5, 6, 7, 1)
    fun shortName(d: Int) = SHORT[d]

    fun dayOfWeek(token: String?): Int? = EN[token?.trim()?.lowercase()]

    /** repeat: daily / weekdays / weekend / weekly (day ile) → maske */
    fun mask(repeat: String?, day: String?, atIfWeekly: Long): Int = when (repeat?.trim()?.lowercase()) {
        "daily" -> EVERY_DAY
        "weekdays" -> WEEKDAYS
        "weekend" -> WEEKEND
        "weekly" -> bit(dayOfWeek(day) ?: Calendar.getInstance().apply { timeInMillis = atIfWeekly }.get(Calendar.DAY_OF_WEEK))
        else -> 0
    }

    private fun at(base: Calendar, h: Int, m: Int) = (base.clone() as Calendar).apply {
        set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }

    /** Tek seferlik alarmın zamanı. day: null / today / tomorrow / monday… */
    fun once(h: Int, m: Int, day: String?, now: Long): Long {
        val n = Calendar.getInstance().apply { timeInMillis = now }
        val c = at(n, h, m)
        val dow = dayOfWeek(day)
        when {
            dow != null -> {
                val ahead = (dow - n.get(Calendar.DAY_OF_WEEK) + 7) % 7
                c.add(Calendar.DAY_OF_YEAR, if (ahead == 0 && c.timeInMillis <= now) 7 else ahead)
            }
            // Gece 01:30'da "yarın 7'ye" denirse kastedilen birkaç saat sonraki sabahtır
            day == "tomorrow" && !(n.get(Calendar.HOUR_OF_DAY) < 4 && c.timeInMillis > now) -> c.add(Calendar.DAY_OF_YEAR, 1)
            c.timeInMillis <= now -> c.add(Calendar.DAY_OF_YEAR, 1)
        }
        return c.timeInMillis
    }

    /** Tekrarlı alarmın [now]'dan sonraki ilk zamanı */
    fun next(h: Int, m: Int, days: Int, now: Long): Long {
        val n = Calendar.getInstance().apply { timeInMillis = now }
        for (i in 0..7) {
            val c = at(n, h, m).apply { add(Calendar.DAY_OF_YEAR, i) }
            if (c.timeInMillis > now && days and bit(c.get(Calendar.DAY_OF_WEEK)) != 0) return c.timeInMillis
        }
        return once(h, m, null, now)
    }

    /** "her gün", "hafta içi", "hafta sonu", "her pazartesi", "Pzt, Çar"; tek seferlikte boş */
    fun daysText(days: Int): String = when {
        days and EVERY_DAY == 0 -> ""
        days == EVERY_DAY -> "her gün"
        days == WEEKDAYS -> "hafta içi"
        days == WEEKEND -> "hafta sonu"
        Integer.bitCount(days) == 1 -> "her " + TR[ORDER.first { days and bit(it) != 0 }]
        else -> ORDER.filter { days and bit(it) != 0 }.joinToString(", ") { SHORT[it] }
    }

    /** "bugün", "yarın", "cumartesi", "12 Ocak" */
    fun dayText(at: Long, now: Long): String {
        val a = Calendar.getInstance().apply { timeInMillis = at }; val n = Calendar.getInstance().apply { timeInMillis = now }
        fun midnight(c: Calendar) = at(c, 12, 0).timeInMillis
        val d = Math.round((midnight(a) - midnight(n)) / 86_400_000.0).toInt()
        return when {
            d <= 0 -> "bugün"; d == 1 -> "yarın"; d < 7 -> TR[a.get(Calendar.DAY_OF_WEEK)]
            else -> java.text.SimpleDateFormat("d MMMM", java.util.Locale.forLanguageTag("tr-TR")).format(java.util.Date(at))
        }
    }

    fun hm(h: Int, m: Int) = "%02d:%02d".format(h, m)

    /** "8 saat 15 dakika sonra" */
    fun inText(at: Long, now: Long): String {
        val min = ((at - now + 59_000) / 60_000).coerceAtLeast(1)
        val d = min / 1440; val h = min % 1440 / 60; val m = min % 60
        return listOfNotNull(if (d > 0) "$d gün" else null, if (h > 0) "$h saat" else null, if (m > 0 && d == 0L) "$m dakika" else null).joinToString(" ") + " sonra"
    }
}
