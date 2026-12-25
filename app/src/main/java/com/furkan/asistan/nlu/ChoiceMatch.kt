package com.furkan.asistan.nlu

/**
 * "Birden fazla kişi var: … Hangisi?" sorusuna verilen cevabı seçeneklerden birine eşler:
 * "ikincisi", "Deniz Kaplan'ı ara", "kaplan olan", "sonuncu". Tek ve net eşleşme yoksa null. Android'e bağlı değil.
 */
object ChoiceMatch {
    private val ORDINALS = mapOf(
        "ilk" to 0, "ilki" to 0, "ilkini" to 0, "birinci" to 0, "1" to 0,
        "ikinci" to 1, "2" to 1, "üçüncü" to 2, "3" to 2, "dördüncü" to 3, "4" to 3, "beşinci" to 4, "5" to 4,
    )
    private val FILLER = setOf(
        "ara", "arar", "misin", "mısın", "olan", "olani", "kisisi", "kisisine", "kisisini", "kisi", "yaz", "gonder", "lutfen",
        "tamam", "evet", "hayir", "diye", "kayitli", "rehberdeki", "e", "a", "ye", "ya", "i", "yi", "ona", "onu",
    )
    private val CANCEL = rx("^(?:hiçbiri|hiçbirini|vazgeç\\w*|iptal\\w*|boş ?ver|hayır|yok|gerek yok|kalsın|neyse)$")

    fun isCancel(said: String): Boolean = CANCEL.matches(TurkishText.normalize(said).replace(",", ""))

    fun pick(options: List<String>, said: String): Int? {
        val n = TurkishText.normalize(said).replace(",", " ").trim()
        if (n.isEmpty() || options.isEmpty()) return null
        if (rx("^(?:en )?son(?:uncu\\w*|daki\\w*)$").matches(n)) return options.lastIndex
        // "ikincisi", "2.", "birinciyi ara"
        for (w in n.split(' ')) {
            val key = w.trimEnd('.').let { x -> ORDINALS.keys.firstOrNull { k -> x == k || (k.length > 3 && x.startsWith(k) && x.length - k.length <= 4) } } ?: continue
            if (n.split(' ').size <= 3) return ORDINALS.getValue(key).takeIf { it in options.indices }
        }
        val exact = options.indexOfFirst { TurkishText.foldForMatch(it) == TurkishText.foldForMatch(said) }
        if (exact >= 0) return exact
        val words = TurkishText.foldForMatch(n.replace("'", " ")).split(' ').filter { it.isNotBlank() && it !in FILLER }
        if (words.isEmpty() || words.size > 5) return null
        fun same(w: String, o: String) = w == o || (o.length >= 3 && w.startsWith(o) && w.length - o.length <= 3) ||
            (w.length >= 3 && o.startsWith(w)) || (o.length >= 5 && TurkishText.levenshtein(w, o) <= 1)
        val hits = options.indices.filter { i ->
            val ow = TurkishText.foldForMatch(options[i]).split(' ').filter { it.isNotBlank() }
            words.all { w -> ow.any { o -> same(w, o) } }
        }
        if (hits.size == 1) return hits.first()
        // Adın tamamı söylendiyse ("deniz" değil "deniz kaplan"), kelime sayısı tutan tek seçenek
        return hits.filter { TurkishText.foldForMatch(options[it]).split(' ').count { w -> w.isNotBlank() } == words.size }.singleOrNull()
            ?.takeIf { words.size > 1 }
    }
}
