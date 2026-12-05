package com.furkan.asistan.productivity

import android.content.ContentValues
import android.content.Context
import android.provider.CalendarContract
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** Telefonun takvimi (Samsung/Google): okuma ve etkinlik ekleme. READ_CALENDAR / WRITE_CALENDAR ister. */
class CalendarHelper(private val context: Context) {
    private val tr = Locale.forLanguageTag("tr-TR")

    data class Event(val title: String, val begin: Long, val allDay: Boolean)

    fun events(dayStart: Long, days: Int = 1): List<Event> {
        val end = dayStart + days * 86_400_000L
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            android.content.ContentUris.appendId(it, dayStart); android.content.ContentUris.appendId(it, end)
        }.build()
        val out = mutableListOf<Event>()
        context.contentResolver.query(
            uri, arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY),
            "${CalendarContract.Instances.VISIBLE} = 1", null, "${CalendarContract.Instances.BEGIN} ASC"
        )?.use { c ->
            while (c.moveToNext()) out += Event(c.getString(0) ?: "(başlıksız)", c.getLong(1), c.getInt(2) == 1)
        }
        return out
    }

    fun describe(dayStart: Long, label: String): String {
        val ev = events(dayStart)
        if (ev.isEmpty()) return "$label takviminde bir şey yok."
        val f = SimpleDateFormat("HH:mm", tr)
        val parts = ev.take(6).map { if (it.allDay) "${it.title} (tüm gün)" else "${f.format(it.begin)} ${it.title}" }
        val more = if (ev.size > 6) " ve ${ev.size - 6} etkinlik daha" else ""
        return "$label ${ev.size} etkinlik var: ${parts.joinToString(", ")}$more."
    }

    /** Yazılabilir birincil takvime etkinlik ekler. Eklenen takvimin adı ya da null. */
    fun add(title: String, begin: Long, minutes: Int): String? {
        var calId = -1L; var calName = ""
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                CalendarContract.Calendars.IS_PRIMARY, CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL),
            "${CalendarContract.Calendars.VISIBLE} = 1 AND ${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR}",
            null, null
        )?.use { c ->
            var best = -1
            while (c.moveToNext()) {
                val score = (if (c.getInt(2) == 1) 2 else 0) + (if (c.getInt(3) >= CalendarContract.Calendars.CAL_ACCESS_OWNER) 1 else 0)
                if (score > best) { best = score; calId = c.getLong(0); calName = c.getString(1) ?: "" }
            }
        }
        if (calId < 0) return null
        val v = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calId)
            put(CalendarContract.Events.TITLE, title)
            put(CalendarContract.Events.DTSTART, begin)
            put(CalendarContract.Events.DTEND, begin + minutes * 60_000L)
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
        }
        context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, v) ?: return null
        return calName
    }

    companion object {
        fun startOfDay(offsetDays: Int): Long = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, offsetDays)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        /** "2026-12-04T09:30", "2026-12-04 09:30", "2026-12-04" → ms (yerel saat) */
        fun parseDateTime(s: String): Long? {
            val t = s.trim().replace(' ', 'T')
            for (p in listOf("yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm", "yyyy-MM-dd")) {
                runCatching { return SimpleDateFormat(p, Locale.US).apply { isLenient = false }.parse(t)!!.time }
            }
            return null
        }
    }
}
