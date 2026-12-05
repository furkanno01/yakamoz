package com.furkan.asistan.gemini

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelRankingTest {

    @Test fun sohbetModelleriniSecer() {
        assertTrue(GeminiClient.isChatModel("gemini-3.8-flash"))
        assertTrue(GeminiClient.isChatModel("gemini-flash-latest"))
        assertFalse(GeminiClient.isChatModel("gemini-3.8-flash-tts"))
        assertFalse(GeminiClient.isChatModel("gemini-3.8-live"))
        assertFalse(GeminiClient.isChatModel("gemini-embedding-001"))
        assertFalse(GeminiClient.isChatModel("gemma-3-27b-it"))
    }

    @Test fun siralama() {
        val ranked = GeminiClient.rank(
            listOf("gemini-3.5-flash-lite", "gemini-2.5-flash", "gemini-3.8-flash", "gemini-3.5-pro", "gemini-flash-latest", "gemini-3.6-flash")
        )
        assertEquals(
            listOf("gemini-flash-latest", "gemini-3.8-flash", "gemini-3.6-flash", "gemini-2.5-flash", "gemini-3.5-flash-lite", "gemini-3.5-pro"),
            ranked
        )
    }
}
