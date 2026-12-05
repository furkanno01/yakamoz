package com.furkan.asistan.nlu

/**
 * Selamlaşma / teşekkür gibi kısa cümlelere yerel cevap (REVIEW P1-11).
 * Ücretsiz Gemini kotası (günde ~20 istek) selamlara harcanmasın. Android'e bağlı değil.
 * Yazım hatası toleransı: "iyi grceler", "iyi gecele3" → "iyi geceler".
 */
object SmallTalk {

    private val TABLE: List<Pair<List<String>, List<String>>> = listOf(
        listOf("iyi geceler", "iyi geceler asistan", "tatlı rüyalar") to
            listOf("İyi geceler {ad}, tatlı rüyalar.", "İyi geceler, iyi dinlen."),
        listOf("iyi akşamlar") to listOf("İyi akşamlar {ad}."),
        listOf("merhaba", "selam", "selamlar", "merhaba asistan", "selam asistan", "merhaba yakamoz", "selam yakamoz") to
            listOf("Merhaba {ad}, nasıl yardımcı olabilirim?", "Selam, dinliyorum."),
        listOf("nasılsın", "naber", "ne haber", "nasıl gidiyor") to
            listOf("İyiyim, teşekkürler. Sen nasılsın?", "İyiyim, senin için ne yapabilirim?"),
        listOf("teşekkürler", "teşekkür ederim", "sağ ol", "sağol", "eyvallah", "çok teşekkürler", "çok sağ ol") to
            listOf("Rica ederim.", "Ne demek, her zaman."),
        listOf("kimsin", "sen kimsin", "adın ne", "senin adın ne", "adın neydi") to
            listOf("Ben Yakamoz, senin kişisel sesli asistanın.", "Adım Yakamoz. Gece denizde parlayan ışık gibi, hep yanındayım."),
    )

    /** Eşleşirse hazır cevap, yoksa null. pick: test için sabitlenebilir. */
    fun reply(text: String, name: String = "", pick: (Int) -> Int = { n -> (System.nanoTime() % n).toInt().let { if (it < 0) -it else it } }): String? {
        val t = TurkishText.normalize(text).replace(Regex("[,.]"), " ").replace(Regex("\\s+"), " ").trim()
        if (t.isEmpty() || t.length > 30) return null
        for ((phrases, answers) in TABLE) {
            if (phrases.any { closeEnough(t, it) }) return withName(answers[pick(answers.size).coerceIn(0, answers.size - 1)], name)
        }
        return null
    }

    /** "{ad}" yerine kullanıcının adı; ad yoksa kelime düşer ("Merhaba, nasıl…"). */
    fun withName(s: String, name: String): String =
        if (name.isBlank()) s.replace(" {ad}", "").replace("{ad}", "") else s.replace("{ad}", name.trim())

    /** Kısa ifadelerde tam eşleşme; 6+ harfte 1, 12+ harfte 2 harf farkı. */
    internal fun closeEnough(said: String, phrase: String): Boolean {
        if (said == phrase) return true
        val tol = when {
            phrase.length >= 12 -> 2
            phrase.length >= 6 -> 1
            else -> 0
        }
        return tol > 0 && kotlin.math.abs(said.length - phrase.length) <= tol && TurkishText.levenshtein(said, phrase) <= tol
    }
}
