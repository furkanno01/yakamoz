package com.furkan.asistan.integration

/**
 * Alarm satırı metninin istenen saate uyup uymadığı (REVIEW P0-1). Android'e bağlı değil; birim testle doğrulanır.
 *
 * Eski timeRegex 19:30 için "07:30"u da kabul ediyordu (sabah alarmı kapanabiliyordu).
 * Kurallar:
 * - Metinde ÖÖ/AM veya ÖS/PM işareti varsa 12 saat → 24 saate çevrilip karşılaştırılır.
 * - İşaret yoksa: telefon 24 saat biçimindeyse saat aynen karşılaştırılır; 12 saat biçimindeyse
 *   yalnızca kendiliğinden açık saatler (0 ya da 13-23) kabul edilir, "7:30" gibi belirsizler REDDEDİLİR.
 */
object AlarmTimeMatcher {
    private val TIME = Regex("(?<!\\d)(\\d{1,2})\\s*[:.]\\s*(\\d{2})(?!\\d)")
    private const val L = "A-Za-zÇĞİÖŞÜçğıöşü"
    private val AM = Regex("(?<![$L])(ÖÖ|öö|AM|am|a\\.m\\.|öğleden önce|ÖĞLEDEN ÖNCE)(?![$L])")
    private val PM = Regex("(?<![$L])(ÖS|ös|PM|pm|p\\.m\\.|öğleden sonra|ÖĞLEDEN SONRA)(?![$L])")

    /** Metinde dakikası [minute] olan bir saat var mı (aday satırları hızlı bulmak için). */
    fun hasMinute(text: String, minute: Int): Boolean =
        TIME.findAll(text).any { it.groupValues[2].toInt() == minute }

    fun matches(text: String, hour: Int, minute: Int, is24h: Boolean): Boolean {
        val am = AM.containsMatchIn(text)
        val pm = PM.containsMatchIn(text)
        for (t in TIME.findAll(text)) {
            val hh = t.groupValues[1].toInt()
            val mm = t.groupValues[2].toInt()
            if (mm != minute || hh !in 0..23) continue
            when {
                am && pm -> continue // aynı satırda iki işaret: belirsiz
                am || pm -> {
                    val h24 = if (hh !in 1..12) hh else if (am) (if (hh == 12) 0 else hh) else (if (hh == 12) 12 else hh + 12)
                    if (h24 == hour) return true
                }
                is24h -> if (hh == hour) return true
                else -> if (hh == hour && (hh == 0 || hh > 12)) return true
            }
        }
        return false
    }
}
