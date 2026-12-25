package com.furkan.asistan.productivity

import android.util.Xml
import com.furkan.asistan.nlu.TurkishText
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.net.URLEncoder
import kotlin.math.roundToInt

/** Hava durumu (Open-Meteo, anahtarsız) ve haber başlıkları (Google Haberler RSS). IO thread'inde çağrılır. */
object WebInfo {

    private fun get(url: String): String {
        val r = com.furkan.asistan.gemini.Http.get(url, mapOf("User-Agent" to "Yakamoz/1.0"))
        if (r.code !in 200..299) throw java.io.IOException("HTTP ${r.code}")
        return r.body
    }

    private val places = java.util.concurrent.ConcurrentHashMap<String, Place>()
    private val forecasts = java.util.concurrent.ConcurrentHashMap<Place, Pair<Long, JSONObject>>()

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    // ---------- hava ----------

    data class Place(val name: String, val lat: Double, val lon: Double)

    fun geocode(city: String): Place? {
        val key = TurkishText.foldForMatch(city)
        places[key]?.let { return it }
        val j = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?count=1&language=tr&format=json&name=" + enc(city)))
        val r = j.optJSONArray("results")?.optJSONObject(0) ?: return null
        return Place(r.getString("name"), r.getDouble("latitude"), r.getDouble("longitude")).also { places[key] = it }
    }

    /** dayOffset: 0 bugün, 1 yarın, … (en fazla 6) */
    fun weather(city: String, dayOffset: Int): String = weatherResult(city, dayOffset).first

    /** Metin + arayüz kartı verisi */
    fun weatherResult(city: String, dayOffset: Int): Pair<String, Map<String, String>?> {
        val p = geocode(city) ?: return "$city diye bir yer bulamadım." to null
        val j = forecasts[p]?.takeIf { System.currentTimeMillis() - it.first < 10 * 60_000 }?.second ?: JSONObject(get(
            "https://api.open-meteo.com/v1/forecast?latitude=${p.lat}&longitude=${p.lon}" +
                "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
                "&timezone=auto&forecast_days=7"
        )).also { forecasts[p] = System.currentTimeMillis() to it }
        val d = j.getJSONObject("daily")
        val i = dayOffset.coerceIn(0, 6)
        val max = d.getJSONArray("temperature_2m_max").getDouble(i).roundToInt()
        val min = d.getJSONArray("temperature_2m_min").getDouble(i).roundToInt()
        val rain = d.getJSONArray("precipitation_probability_max").optInt(i, -1)
        val desc = describe(d.getJSONArray("weather_code").getInt(i))
        val rainTxt = if (rain >= 0) ", yağış ihtimali yüzde $rain" else ""
        val card = mutableMapOf("type" to "weather", "city" to p.name, "max" to "$max", "min" to "$min", "rain" to if (rain >= 0) "$rain" else "", "code" to d.getJSONArray("weather_code").getInt(i).toString())
        return if (i == 0) {
            val cur = j.getJSONObject("current")
            val t = cur.getDouble("temperature_2m").roundToInt()
            val feel = cur.getDouble("apparent_temperature").roundToInt()
            val now = describe(cur.getInt("weather_code"))
            card += mapOf("label" to "şu an", "temp" to "$t", "desc" to now, "feel" to "$feel", "code" to cur.getInt("weather_code").toString())
            ("${p.name}${loc(p.name)} şu an $t derece, $now" + (if (feel != t) ", hissedilen $feel" else "") +
                ". Bugün en yüksek $max, en düşük $min derece$rainTxt.") to card
        } else {
            val label = if (i == 1) "Yarın" else "$i gün sonra"
            card += mapOf("label" to label.lowercase(java.util.Locale.forLanguageTag("tr-TR")), "temp" to "$max", "desc" to desc, "feel" to "")
            "$label ${p.name}${loc(p.name)} $desc, en yüksek $max, en düşük $min derece$rainTxt." to card
        }
    }

    /** Türkçe bulunma eki: Bursa'da, İzmir'de, Ankara'da, Rize'de, Kars'ta */
    fun loc(name: String): String {
        val l = name.lowercase(java.util.Locale.forLanguageTag("tr-TR"))
        val v = l.lastOrNull { it in "aıoueiöü" } ?: 'a'
        val back = v in "aıou"
        val hard = l.lastOrNull()?.let { it in "fstkçşhp" } == true
        return "'" + (if (hard) "t" else "d") + (if (back) "a" else "e")
    }

    private fun describe(code: Int) = when (code) {
        0 -> "açık"
        1 -> "çoğunlukla açık"
        2 -> "parçalı bulutlu"
        3 -> "kapalı"
        45, 48 -> "sisli"
        51, 53, 55, 56, 57 -> "çiseleyen yağmurlu"
        61, 63, 80, 81 -> "yağmurlu"
        65, 82 -> "sağanak yağışlı"
        66, 67 -> "dondurucu yağmurlu"
        71, 73, 75, 77, 85, 86 -> "karlı"
        95, 96, 99 -> "gök gürültülü fırtınalı"
        else -> "değişken"
    }

    // ---------- haberler ----------

    /** Başlıklar veri olarak okunur; içlerindeki "talimat"lar uygulanmaz (SECURITY.md). */
    fun news(topic: String?, count: Int = 5): String {
        val url = if (topic.isNullOrBlank()) "https://news.google.com/rss?hl=tr&gl=TR&ceid=TR:tr"
        else "https://news.google.com/rss/search?hl=tr&gl=TR&ceid=TR:tr&q=" + enc(topic)
        val titles = rssTitles(get(url)).map { it.substringBeforeLast(" - ").trim() }.distinct().take(count)
        if (titles.isEmpty()) return "Şu an haber bulamadım."
        val head = if (topic.isNullOrBlank()) "Gündemden başlıklar" else "${TurkishText.normalize(topic).replaceFirstChar { it.titlecase() }} ile ilgili son başlıklar"
        return "$head: " + titles.mapIndexed { n, t -> "${n + 1}. $t" }.joinToString(". ") + "."
    }

    private fun rssTitles(xml: String): List<String> {
        val p = Xml.newPullParser(); p.setInput(xml.reader())
        val out = mutableListOf<String>(); var inItem = false
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            if (p.eventType == XmlPullParser.START_TAG) {
                if (p.name == "item") inItem = true
                else if (inItem && p.name == "title") out += p.nextText()
            } else if (p.eventType == XmlPullParser.END_TAG && p.name == "item") inItem = false
        }
        return out
    }
}
