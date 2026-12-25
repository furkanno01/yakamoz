package com.furkan.asistan.productivity

import java.util.Calendar

/** Tekrarlı hatırlatma takvimi. Android'e bağlı değil (birim testli). Yaz/kış saati geçişinde yerel saat korunur. */
object Repeat {
    const val NONE = ""
    const val DAILY = "daily"
    const val WEEKDAYS = "weekdays"
    const val WEEKLY = "weekly"
    val ALL = listOf(DAILY, WEEKDAYS, WEEKLY)

    fun clean(v: String?): String = v?.trim()?.lowercase()?.takeIf { it in ALL } ?: NONE

    /** [at] zamanından sonra, [now]'dan ileri ilk tekrar */
    fun next(at: Long, repeat: String, now: Long): Long {
        if (repeat !in ALL) return at
        val c = Calendar.getInstance().apply { timeInMillis = at }
        do {
            c.add(Calendar.DAY_OF_YEAR, if (repeat == WEEKLY) 7 else 1)
            while (repeat == WEEKDAYS && isWeekend(c)) c.add(Calendar.DAY_OF_YEAR, 1)
        } while (c.timeInMillis <= now)
        return c.timeInMillis
    }

    /** Kurulurken: geçmiş ya da hafta sonuna denk gelen başlangıcı ilk uygun güne kaydır */
    fun first(at: Long, repeat: String, now: Long): Long {
        if (repeat !in ALL) return at
        val c = Calendar.getInstance().apply { timeInMillis = at }
        return if (at > now && !(repeat == WEEKDAYS && isWeekend(c))) at else next(at, repeat, now)
    }

    /** "her gün saat 09:00", "hafta içi her gün saat 07:30", "her Pazartesi saat 08:00" */
    fun describe(at: Long, repeat: String): String {
        val c = Calendar.getInstance().apply { timeInMillis = at }
        val hm = "%02d:%02d".format(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
        val day = listOf("", "pazar", "pazartesi", "salı", "çarşamba", "perşembe", "cuma", "cumartesi")[c.get(Calendar.DAY_OF_WEEK)]
        return when (repeat) {
            DAILY -> "her gün saat $hm"
            WEEKDAYS -> "hafta içi her gün saat $hm"
            WEEKLY -> "her $day saat $hm"
            else -> "saat $hm"
        }
    }

    private fun isWeekend(c: Calendar) = c.get(Calendar.DAY_OF_WEEK).let { it == Calendar.SATURDAY || it == Calendar.SUNDAY }
}
