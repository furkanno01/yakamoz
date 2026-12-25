package com.furkan.asistan.nlu

import com.furkan.asistan.alarm.AlarmTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class AlarmTest {
    private val p = LocalCommandParser()
    private fun one(t: String) = p.parse(t).let { assertEquals("$t -> $it", 1, it.calls.size); it.calls.single() }
    private fun t(y: Int, mo: Int, d: Int, h: Int, m: Int) = Calendar.getInstance().apply { clear(); set(y, mo - 1, d, h, m) }.timeInMillis

    @Test fun cumleler() {
        fun a(vararg x: Pair<String, Any>) = mapOf(*x)
        assertEquals(a("hour" to 7, "minute" to 0, "repeat" to "weekdays"), one("hafta içi 7'ye alarm kur").args)
        assertEquals(a("hour" to 7, "minute" to 30, "repeat" to "weekdays"), one("beni hafta içi her gün 7 buçukta uyandır").args)
        assertEquals(a("hour" to 6, "minute" to 0, "repeat" to "daily"), one("her sabah 6'da alarm kur").args)
        assertEquals(a("hour" to 10, "minute" to 0, "repeat" to "weekend"), one("hafta sonu 10'a alarm kur").args)
        assertEquals(a("hour" to 9, "minute" to 0, "day" to "saturday"), one("cumartesi 9'a alarm kur").args)
        assertEquals(a("hour" to 8, "minute" to 0, "day" to "monday", "repeat" to "weekly"), one("her pazartesi 8'de alarm kur").args)
        assertEquals(a("hour" to 7, "minute" to 0), one("7'ye alarm kur").args)
        assertEquals(a("in_minutes" to 20), one("20 dakika sonra beni uyandır").args)
        assertEquals(a("in_minutes" to 30), one("yarım saat sonra uyandır").args)
        assertTrue(p.parse("pazartesi ve çarşamba 7'ye alarm kur").calls.none { it.name == "set_alarm" && !it.args.containsKey("day") })
    }

    @Test fun calarken() {
        assertEquals("snooze_alarm", one("alarmı ertele").name)
        assertEquals(mapOf("minutes" to 5), one("5 dakika ertele").args)
        assertEquals(mapOf("minutes" to 10), one("10 dakika daha").args)
        for (x in listOf("alarmlarım", "alarmlarımı oku", "alarmım var mı", "hangi alarmlar var")) assertEquals(x, "show_alarms", one(x).name)
        assertTrue(p.parse("cumartesi alarmını kapat").calls.isEmpty())
    }

    @Test fun zaman() {
        val cumaOgle = t(2026, 12, 25, 14, 0)
        assertEquals(t(2026, 12, 26, 7, 0), AlarmTime.once(7, 0, null, cumaOgle))
        assertEquals(t(2026, 12, 25, 19, 0), AlarmTime.once(19, 0, null, cumaOgle))
        assertEquals(t(2026, 12, 26, 19, 0), AlarmTime.once(19, 0, "tomorrow", cumaOgle))
        assertEquals(t(2026, 12, 25, 7, 0), AlarmTime.once(7, 0, "tomorrow", t(2026, 12, 25, 1, 30)))
        assertEquals(t(2026, 12, 28, 8, 0), AlarmTime.once(8, 0, "monday", cumaOgle))
        assertEquals(t(2027, 1, 1, 8, 0), AlarmTime.once(8, 0, "friday", cumaOgle))
        assertEquals(t(2026, 12, 28, 7, 0), AlarmTime.next(7, 0, AlarmTime.WEEKDAYS, cumaOgle))
        assertEquals(t(2026, 12, 26, 10, 0), AlarmTime.next(10, 0, AlarmTime.WEEKEND, cumaOgle))
        assertEquals("hafta içi", AlarmTime.daysText(AlarmTime.mask("weekdays", null, 0)))
        assertEquals("her pazartesi", AlarmTime.daysText(AlarmTime.mask("weekly", "monday", 0)))
        assertEquals("yarın", AlarmTime.dayText(t(2026, 12, 26, 0, 5), t(2026, 12, 25, 23, 50)))
        assertEquals("8 saat 15 dakika sonra", AlarmTime.inText(t(2026, 12, 26, 7, 0), t(2026, 12, 25, 22, 45)))
    }
}
