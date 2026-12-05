package com.furkan.asistan.memory

import com.furkan.asistan.nlu.TurkishText

/** Hafıza eşleştirme kuralları (REVIEW P1-25, P1-7, P1-11). Android'e bağlı değil; birim testle doğrulanır. */
object MemoryMatch {

    /** Takma ad/yer adından sonra gelebilecek Türkçe iyelik/hal ekleri ("annem" → "annemi", "babamla", "işe"). */
    val SUFFIXES: List<String> = listOf(
        "", "m", "mı", "mi", "mu", "mü", "ma", "me", "mdan", "mden", "mla", "mle", "mın", "min", "mun", "mün",
        "ı", "i", "u", "ü", "a", "e", "ya", "ye", "yı", "yi", "yu", "yü",
        "dan", "den", "tan", "ten", "da", "de", "ta", "te", "la", "le", "yla", "yle",
        "nın", "nin", "nun", "nün", "ın", "in", "un", "ün", "na", "ne", "nı", "ni", "nu", "nü", "ndan", "nden",
    )

    /**
     * Söylenen ifadeyi kayıtlı anahtara çözer: tam eşleşme ya da anahtar + yalnızca bir Türkçe ek.
     * Eskiden "baba" kayıtlıyken "babaanne" (4 harf fark) → baba oluyordu; "iş" kayıtlıyken "işkur" → iş.
     */
    fun resolveKey(map: Map<String, String>, spoken: String): String? {
        if (map.isEmpty()) return null
        map[spoken]?.let { return it }
        return map.entries
            .filter { (key, _) -> spoken.startsWith(key) && spoken.substring(key.length) in SUFFIXES }
            .maxByOrNull { it.key.length }?.value
    }

    /** "unut" komutunda konu sayılmayacak zamir/genel kelimeler. */
    val VAGUE_TOPICS: Set<String> = setOf(
        "onu", "bunu", "şunu", "her şeyi", "hepsini", "boşver", "bırak", "bunları", "onları", "şunları", "tümünü", "hepsi",
    )

    /**
     * Konuya uyan bilgiler: konunun her kelimesi bilgideki bir kelimenin başı olmalı (en az 3 harf).
     * Eskiden alt dize eşleşmesi vardı: "onu" → "Telefonu …" siliniyordu.
     */
    fun matchFacts(facts: List<String>, topic: String): List<String> {
        val qs = TurkishText.foldForMatch(topic).split(' ').filter { it.isNotBlank() }
        if (qs.isEmpty() || qs.any { it.length < 3 }) return emptyList()
        return facts.filter { fact ->
            val words = TurkishText.foldForMatch(fact).split(' ')
            qs.all { q -> words.any { it.startsWith(q) } }
        }
    }

    /** Rutin tetiğinde küçük yazım hatası toleransı ("günaydın" ≈ "günaydın"); tek ve en yakın aday. */
    fun closestTrigger(triggers: Collection<String>, said: String): String? {
        if (said.isBlank()) return null
        if (said in triggers) return said
        val scored = triggers.mapNotNull { t ->
            val tol = when {
                t.length >= 12 -> 2
                t.length >= 6 -> 1
                else -> 0
            }
            if (tol == 0 || kotlin.math.abs(t.length - said.length) > tol) return@mapNotNull null
            val d = TurkishText.levenshtein(t, said)
            if (d <= tol) t to d else null
        }
        val best = scored.minOfOrNull { it.second } ?: return null
        val top = scored.filter { it.second == best }
        return if (top.size == 1) top.first().first else null
    }

    /**
     * Karar 2: Gemini'ye yalnızca soruyla ilgili kişisel bağlam gider.
     * Bir bilgi ilgilidir: sorudaki (≥4 harf) bir kelimenin ilk 4 harfi bilgideki bir kelimenin başıyla aynıysa.
     * Takma ad/yer: soruda anahtar + Türkçe ek geçiyorsa.
     */
    fun relevantContext(
        query: String,
        facts: List<String>,
        aliases: Map<String, String>,
        places: Map<String, String>,
    ): String {
        val qWords = TurkishText.foldForMatch(query).split(' ').filter { it.length >= 4 }
        fun related(text: String): Boolean {
            val words = TurkishText.foldForMatch(text).split(' ').filter { it.length >= 4 }
            return qWords.any { q -> words.any { w -> w.take(4) == q.take(4) } }
        }
        val qTokens = TurkishText.normalize(query).split(' ')
        fun mentioned(key: String): Boolean = qTokens.any { t -> t == key || (t.startsWith(key) && t.substring(key.length) in SUFFIXES) }
        val parts = mutableListOf<String>()
        facts.filter { related(it) }.takeIf { it.isNotEmpty() }?.let { parts += "Kullanıcının kaydettiği ilgili bilgiler: " + it.joinToString("; ") }
        aliases.filterKeys { mentioned(it) }.takeIf { it.isNotEmpty() }?.let { m -> parts += "Kişi takma adları: " + m.entries.joinToString("; ") { "${it.key} = ${it.value}" } }
        places.filterKeys { mentioned(it) }.takeIf { it.isNotEmpty() }?.let { m -> parts += "Kayıtlı yerler: " + m.keys.joinToString(", ") }
        return parts.joinToString("\n")
    }
}
