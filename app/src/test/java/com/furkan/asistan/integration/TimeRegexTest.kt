package com.furkan.asistan.integration

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeRegexTest {
    private fun r(h: Int, m: Int) = AssistantAccessibilityService.timeRegex(h, m)

    @Test fun eslesir() {
        assertTrue(r(7, 0).containsMatchIn("07:00"))
        assertTrue(r(7, 0).containsMatchIn("7:00 ÖÖ"))
        assertTrue(r(19, 30).containsMatchIn("19:30"))
        assertTrue(r(19, 30).containsMatchIn("7:30 ÖS"))
        assertTrue(r(6, 45).containsMatchIn("Alarm, 06:45, Pzt Sal"))
    }

    @Test fun eslesmez() {
        assertFalse(r(7, 0).containsMatchIn("17:00"))
        assertFalse(r(7, 0).containsMatchIn("07:05"))
        assertFalse(r(7, 0).containsMatchIn("07:001"))
    }
}
