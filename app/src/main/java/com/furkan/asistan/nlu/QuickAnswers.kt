package com.furkan.asistan.nlu

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.Calendar

/**
 * Yapay zekâya hiç gitmeden, internetsiz ve anında cevaplanan küçük sorular:
 * hesap ("250'nin yüzde 18'i kaç"), tarih ("yılbaşına kaç gün kaldı"), yazı tura, zar, rastgele sayı.
 * Emin olunmayan her şeyde null döner (soru normal akışa devam eder). Android'e bağlı değil.
 */
object QuickAnswers {

    fun reply(text: String, now: Calendar = Calendar.getInstance(), rnd: (Int) -> Int = { kotlin.random.Random.nextInt(it) }): String? {
        val t = TurkishText.normalize(text)
        if (t.isEmpty() || t.length > 90) return null
        return chance(t, rnd) ?: dates(t, now) ?: percent(t) ?: math(t)
    }

    /** "tekrar et", "ne dedin", "bir daha söyle" → son cevap yeniden okunur */
    fun isRepeatRequest(text: String): Boolean =
        rx("^(?:anlamadım |duymadım |anlayamadım )?(?:tekrar (?:et|eder misin|söyle|söyler misin|oku)|tekrarla|(?:bir|1|bi) daha (?:söyle|oku|de)|ne dedin|ne demiştin)$")
            .matches(TurkishText.normalize(text).replace(",", ""))

    // ---------- şans ----------

    private fun chance(t: String, rnd: (Int) -> Int): String? {
        if (rx("^(?:bir )?yazı(?: mı)? tura(?: mı)?(?: at(?:ar mısın|alım)?)?$").matches(t)) return if (rnd(2) == 0) "Yazı geldi." else "Tura geldi."
        if (rx("^(?:2|çift|iki) zar at(?:ar mısın)?$").matches(t)) { val a = rnd(6) + 1; val b = rnd(6) + 1; return "$a ve $b geldi, toplam ${a + b}." }
        if (rx("^(?:bir )?zar at(?:ar mısın)?$").matches(t)) return "${rnd(6) + 1} geldi."
        rx("^(\\d{1,6}) (?:ile|ila|den|dan) (\\d{1,6}) aras\\w* (?:rastgele )?(?:bir )?sayı (?:tut|söyle|seç|ver)$").find(t)?.let {
            val a = it.groupValues[1].toInt(); val b = it.groupValues[2].toInt()
            val lo = minOf(a, b); val hi = maxOf(a, b)
            return "${lo + rnd(hi - lo + 1)}."
        }
        return null
    }

    // ---------- tarih ----------

    private val MONTHS = listOf("ocak", "şubat", "mart", "nisan", "mayıs", "haziran", "temmuz", "ağustos", "eylül", "ekim", "kasım", "aralık")
    private val MONTH_NAMES = listOf("Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık")
    private val DAY_NAMES = listOf("", "Pazar", "Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma", "Cumartesi")
    private val SPECIAL = listOf(
        "yılbaşı" to (1 to 1), "yeni yıl" to (1 to 1), "sevgililer günü" to (14 to 2), "kadınlar günü" to (8 to 3),
        "çocuk bayramı" to (23 to 4), "gençlik bayramı" to (19 to 5), "zafer bayramı" to (30 to 8),
        "cumhuriyet bayramı" to (29 to 10), "öğretmenler günü" to (24 to 11),
    )

    private fun dates(t: String, now: Calendar): String? {
        val today = (now.clone() as Calendar).apply { set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        fun plus(n: Int) = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, n) }
        fun say(c: Calendar) = "${c.get(Calendar.DAY_OF_MONTH)} ${MONTH_NAMES[c.get(Calendar.MONTH)]} ${DAY_NAMES[c.get(Calendar.DAY_OF_WEEK)]}"

        if (rx("^(?:bugün (?:günlerden ne|hangi gün|ayın kaçı|ne günü|tarih ne)|bugünün tarihi(?: ne| nedir)?)$").matches(t)) return "Bugün ${say(today)}."
        // "3 gün sonra günlerden ne", "yarın ayın kaçı"
        rx("^(?:(\\d{1,3}) (gün|hafta) sonra|(yarın|öbür gün|dün)) (?:günlerden ne|hangi gün|ayın kaçı|tarih ne|ne günü)(?: olacak| olur|ydı|dı|du)?$").find(t)?.let {
            val n = it.groupValues[1].toIntOrNull()?.let { x -> if (it.groupValues[2] == "hafta") x * 7 else x }
                ?: when (it.groupValues[3]) { "yarın" -> 1; "dün" -> -1; else -> 2 }
            return "${say(plus(n))}."
        }

        val asksLeft = rx("\\bkaç gün (?:kaldı|var)\\b").containsMatchIn(t)
        val asksDay = rx("\\b(?:hangi gün|günlerden ne|haftanın hangi günü)\\w*\\b").containsMatchIn(t)
        if (!asksLeft && !asksDay) return null
        val (d, m, label) = findDate(t) ?: return null
        val target = (today.clone() as Calendar).apply { isLenient = false; set(Calendar.MONTH, 0); set(Calendar.DAY_OF_MONTH, 1) }
        val ok = runCatching { target.set(Calendar.DAY_OF_MONTH, 1); target.set(Calendar.MONTH, m - 1); target.set(Calendar.DAY_OF_MONTH, d); target.timeInMillis }.isSuccess
        if (!ok) return null
        if (target.before(today)) runCatching { target.add(Calendar.YEAR, 1) }
        val days = Math.round((target.timeInMillis - today.timeInMillis) / 86_400_000.0).toInt()
        val dayName = DAY_NAMES[target.get(Calendar.DAY_OF_WEEK)]
        return if (asksLeft) when (days) {
            0 -> "$label bugün."
            1 -> "$label yarın."
            else -> "$label için $days gün kaldı, $dayName gününe denk geliyor."
        } else "$label $dayName gününe denk geliyor."
    }

    private fun findDate(t: String): Triple<Int, Int, String>? {
        for ((name, dm) in SPECIAL) if (t.contains(name)) return Triple(dm.first, dm.second, name.replaceFirstChar { if (it == 'i') "İ" else it.titlecase() })
        val m = rx("(?<!\\d)(\\d{1,2}) (${MONTHS.joinToString("|")})").find(t) ?: return null
        val d = m.groupValues[1].toInt(); val mo = MONTHS.indexOf(m.groupValues[2]) + 1
        if (d !in 1..31) return null
        return Triple(d, mo, "$d ${MONTH_NAMES[mo - 1]}")
    }

    // ---------- hesap ----------

    /** "1.250,50" → 1250.50 ; "3.5" → 3.5 ; "2.000" → 2000 */
    internal fun number(raw: String): BigDecimal? {
        var s = raw.trim()
        s = if (s.contains(',')) s.replace(".", "").replace(',', '.')
        else if (rx("^\\d{1,3}(\\.\\d{3})+$").matches(s)) s.replace(".", "") else s
        return s.toBigDecimalOrNull()
    }

    private const val NUM = "(\\d[\\d.,]*)"
    private const val UNIT = "(?: ?(?:lira|tl|liranın|liraya|liradan|lirada|euro|dolar))?"
    private const val ASK = "(?: ?(?:kaç|ne kadar|nedir|ne|kaçtır))?(?: ?(?:eder|yapar|olur|lira|tl))*"

    private fun percent(t: String): String? {
        val s = t.trimEnd('?', '=', ' ')
        val hundred = BigDecimal(100)
        // "250'nin yüzde 18'i kaç"
        rx("^$NUM$UNIT ?'?(?:nin|nın|nun|nün|in|ın|un|ün)? yüzde $NUM ?'?(?:i|ı|u|ü|si|sı|su|sü)?$ASK$").find(s)?.let {
            val a = number(it.groupValues[1]) ?: return null; val p = number(it.groupValues[2]) ?: return null
            return "Yüzde ${fmt(p)}, ${fmt(a * p / hundred)} eder."
        }
        // "yüzde 18'i kaç 250'nin"
        rx("^yüzde $NUM ?'?(?:i|ı|u|ü|si|sı|su|sü)? (?:kaç |ne kadar )?$NUM$UNIT ?'?(?:nin|nın|nun|nün|in|ın|un|ün)?$ASK$").find(s)?.let {
            val p = number(it.groupValues[1]) ?: return null; val a = number(it.groupValues[2]) ?: return null
            return "Yüzde ${fmt(p)}, ${fmt(a * p / hundred)} eder."
        }
        // "1000'e yüzde 20 ekle", "1000 lira artı yüzde 20 kdv"
        rx("^$NUM$UNIT ?'?(?:ye|ya|e|a)?(?: artı)? yüzde $NUM(?: kdv| zam)? ?(?:ekle|eklersen|ekleyince|eklenirse|zam yap|zam gelirse)?$ASK$").find(s)?.takeIf { rx("ekle|artı|zam|kdv").containsMatchIn(s) }?.let {
            val a = number(it.groupValues[1]) ?: return null; val p = number(it.groupValues[2]) ?: return null
            return "${fmt(a + a * p / hundred)} eder. Eklenen tutar ${fmt(a * p / hundred)}."
        }
        // "1000'den yüzde 20 çıkar / düş / indirim"
        rx("^$NUM$UNIT ?'?(?:den|dan|ten|tan|de|da|te|ta|ye|ya|e|a)?(?: eksi)? yüzde $NUM ?(?:çıkar|çıkarsan|düş|düşersen|indirim(?: yap| yaparsan| olursa)?|indirimli|eksilt)$ASK$").find(s)?.let {
            val a = number(it.groupValues[1]) ?: return null; val p = number(it.groupValues[2]) ?: return null
            return "${fmt(a - a * p / hundred)} kalır. Düşülen tutar ${fmt(a * p / hundred)}."
        }
        return null
    }

    private fun math(t: String): String? {
        var s = t.replace(rx("^(?:hesapla|söyle)\\s+"), "")
            .replace(rx("\\s*(?:=|\\?|eşittir|(?:kaç|ne)(?: eder| yapar| olur)?|kaçtır|hesapla|toplam(?:ı)?)\\s*$"), "")
            .replace(rx("\\s*(?:=|kaç|eder)\\s*$"), "")
        rx("^$NUM ?'?(?:nin|nın|nun|nün|in|ın|un|ün)? karesi$").find(s)?.let { val a = number(it.groupValues[1]) ?: return null; return "${fmt(a * a)}." }
        rx("^$NUM ?'?(?:nin|nın|nun|nün|in|ın|un|ün)? karekökü$").find(s)?.let { val a = number(it.groupValues[1]) ?: return null; return "${fmt(a.sqrt(MathContext(16)))}." }
        s = s.replace(rx("\\b(?:artı|topla)\\b"), "+").replace(rx("\\beksi\\b"), "-")
            .replace(rx("\\b(?:çarpı|kere|kez|x)\\b"), "*").replace("×", "*").replace(rx("(?<=\\d)x(?=\\d)"), "*")
            .replace(rx("\\bbölü\\b"), "/").replace("÷", "/")
        if (!rx("^[\\d\\s.,+\\-*/()]+$").matches(s) || !rx("\\d\\s*[+\\-*/]\\s*[\\d(]").containsMatchIn(s)) return null
        // Tarih/telefon gibi görünen "12-05-2026", "0532-123" hesap değildir
        if (rx("\\d-\\d+-\\d|(?<!\\d)0\\d{2,}").containsMatchIn(s)) return null
        return when (val r = runCatching { Expr(s).parse() }.getOrElse { if (it is ArithmeticException) return "Sıfıra bölemem." else return null }) {
            null -> null
            else -> "${fmt(r)} eder."
        }
    }

    /** Küçük özyinelemeli çözücü: + - * / ve parantez */
    private class Expr(private val s: String) {
        private var i = 0
        private fun ws() { while (i < s.length && s[i] == ' ') i++ }
        fun parse(): BigDecimal? { val v = sum(); ws(); return if (i == s.length) v else null }
        private fun sum(): BigDecimal {
            var v = term()
            while (true) { ws(); v = when (s.getOrNull(i)) { '+' -> { i++; v + term() }; '-' -> { i++; v - term() }; else -> return v } }
        }
        private fun term(): BigDecimal {
            var v = factor()
            while (true) { ws(); v = when (s.getOrNull(i)) { '*' -> { i++; v * factor() }
                '/' -> { i++; val d = factor(); if (d.signum() == 0) throw ArithmeticException(); v.divide(d, MathContext(20)) }
                else -> return v } }
        }
        private fun factor(): BigDecimal {
            ws()
            if (s.getOrNull(i) == '-') { i++; return factor().negate() }
            if (s.getOrNull(i) == '(') { i++; val v = sum(); ws(); require(s.getOrNull(i) == ')'); i++; return v }
            val st = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.' || s[i] == ',')) i++
            return requireNotNull(number(s.substring(st, i)))
        }
    }

    /** Türkçe biçim: 1250.5 → "1.250,5"; en çok 4 ondalık */
    internal fun fmt(v: BigDecimal): String {
        val r = v.setScale(if (v.abs() >= BigDecimal(100)) 2 else 4, RoundingMode.HALF_UP).stripTrailingZeros()
        val p = r.abs().toPlainString().split('.')
        val int = p[0].reversed().chunked(3).joinToString(".").reversed()
        return (if (r.signum() < 0) "eksi " else "") + int + (p.getOrNull(1)?.let { ",$it" } ?: "")
    }
}
