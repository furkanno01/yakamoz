package com.furkan.asistan.gemini

import android.util.Log
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Küçük HTTP yardımcısı. Bağlantı istekten sonra KAPATILMAZ, havuzda bekler: sonraki istek yeni bir
 * TLS el sıkışması (mobil internette 150-500 ms) beklemez. Hata olursa bağlantı atılır.
 */
object Http {
    class Response(val code: Int, val body: String)

    fun postJson(url: String, headers: Map<String, String>, body: String, connectMs: Int, readMs: Int): Response {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = connectMs
            c.readTimeout = readMs
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            return read(c)
        } catch (e: Exception) {
            c.disconnect(); throw e
        }
    }

    fun get(url: String, headers: Map<String, String> = emptyMap(), connectMs: Int = 6_000, readMs: Int = 8_000): Response {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = connectMs; c.readTimeout = readMs
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            return read(c)
        } catch (e: Exception) {
            c.disconnect(); throw e
        }
    }

    /** Akış sonuna kadar okunup kapatılmalı; yoksa bağlantı havuza dönmez. */
    private fun read(c: HttpURLConnection): Response {
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        return Response(code, stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: "")
    }

    private val lastWarm = ConcurrentHashMap<String, Long>()

    /**
     * Kullanıcı konuşmaya başlarken bağlantıyı önden kurar (anahtar ya da veri gönderilmez).
     * Cümle bitince istek hazır bağlantıdan gider.
     */
    fun warmUp(origin: String) {
        val now = System.currentTimeMillis()
        if (now - (lastWarm[origin] ?: 0L) < 45_000) return
        lastWarm[origin] = now
        runCatching { get("$origin/", connectMs = 3_000, readMs = 3_000) }
            .onSuccess { Log.i("Asistan", "bağlantı hazır: $origin ${System.currentTimeMillis() - now} ms") }
    }
}
