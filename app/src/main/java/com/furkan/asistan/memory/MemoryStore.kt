package com.furkan.asistan.memory

import android.content.Context
import com.furkan.asistan.nlu.TurkishText
import org.json.JSONObject

/**
 * Basit kalıcı hafıza (Phase 3a): kişi takma adları ("annem" → "Ayşe Yılmaz") ve yerler ("ev" → adres).
 * Kullanıcı Ayarlar > Hafıza ekranından görür ve siler (SECURITY.md §4). Phase 4'te Room'a taşınacak.
 */
class MemoryStore(context: Context) {

    private val prefs = context.getSharedPreferences("asistan_memory", Context.MODE_PRIVATE)

    private fun load(key: String): MutableMap<String, String> {
        val o = runCatching { JSONObject(prefs.getString(key, "{}")!!) }.getOrDefault(JSONObject())
        return o.keys().asSequence().associateWith { o.getString(it) }.toMutableMap()
    }

    private fun save(key: String, map: Map<String, String>) =
        prefs.edit().putString(key, JSONObject(map).toString()).apply()

    // ---- kişi takma adları ----

    fun aliases(): Map<String, String> = load(KEY_ALIASES)

    fun setAlias(alias: String, contactName: String) {
        val m = load(KEY_ALIASES); m[norm(alias)] = contactName.trim(); save(KEY_ALIASES, m)
    }

    fun removeAlias(alias: String) {
        val m = load(KEY_ALIASES); m.remove(norm(alias)); save(KEY_ALIASES, m)
    }

    /** "annem", "annemi", "anneme", "annemden" → kayıtlı kişi adı */
    fun resolveAlias(spoken: String): String? {
        val m = load(KEY_ALIASES)
        if (m.isEmpty()) return null
        // Türkçe hal ekleri: yalnızca bilinen eklerle (P1-25: "babaanne" → "baba" olmasın)
        return MemoryMatch.resolveKey(m, norm(spoken))
    }

    // ---- yerler ----

    fun places(): Map<String, String> = load(KEY_PLACES)

    fun setPlace(name: String, address: String) {
        val m = load(KEY_PLACES); m[norm(name)] = address.trim(); save(KEY_PLACES, m)
    }

    fun removePlace(name: String) {
        val m = load(KEY_PLACES); m.remove(norm(name)); save(KEY_PLACES, m)
    }

    /** "eve", "evime", "işe", "iş yerine" → kayıtlı adres */
    fun resolvePlace(spoken: String): String? {
        val m = load(KEY_PLACES)
        val s = norm(spoken)
        m[s]?.let { return it }
        val synonyms = mapOf("ev" to listOf("eve", "evime", "evim", "eve git"), "iş" to listOf("işe", "işyeri", "iş yeri", "iş yerine", "ofis", "ofise", "işyerine"))
        for ((key, forms) in synonyms) if (s in forms || s == key) m[key]?.let { return it }
        // P1-25: "işkur" → "iş" olmasın; yalnızca bilinen eklerle
        return MemoryMatch.resolveKey(m, s)
    }

    // ---- kişisel bilgiler ("bunu hatırla") ----

    fun facts(): List<String> = runCatching {
        val a = org.json.JSONArray(prefs.getString(KEY_FACTS, "[]")); List(a.length()) { a.getString(it) }
    }.getOrDefault(emptyList())

    private fun saveFacts(l: List<String>) = prefs.edit().putString(KEY_FACTS, org.json.JSONArray(l.takeLast(MAX_FACTS)).toString()).apply()

    fun addFact(fact: String): Boolean {
        val f = fact.trim().removeSuffix(".")
        if (f.isEmpty() || facts().any { it.equals(f, true) }) return false
        saveFacts(facts() + f); return true
    }

    /** Konu kelimesini içeren bilgileri siler; silinenler döner. */
    fun forgetFacts(topic: String): List<String> {
        // P1-7: kelime başı eşleşmesi, en az 3 harf ("onu" → "Telefonu …" silinmesin)
        val all = facts()
        val gone = MemoryMatch.matchFacts(all, topic)
        val keep = all.filterNot { it in gone }
        if (gone.isNotEmpty()) saveFacts(keep)
        return gone
    }

    fun removeFact(fact: String) = saveFacts(facts().filterNot { it == fact })

    // ---- rutinler: tetikleyici cümle → komut listesi ----

    fun routines(): Map<String, List<String>> = runCatching {
        val o = JSONObject(prefs.getString(KEY_ROUTINES, "{}")!!)
        o.keys().asSequence().associateWith { k -> val a = o.getJSONArray(k); List(a.length()) { a.getString(it) } }
    }.getOrDefault(emptyMap())

    fun stepsOf(trigger: String): List<String>? = routines()[norm(trigger)]

    fun setRoutine(trigger: String, steps: List<String>) {
        val o = runCatching { JSONObject(prefs.getString(KEY_ROUTINES, "{}")!!) }.getOrDefault(JSONObject())
        o.put(norm(trigger), org.json.JSONArray(steps.map { it.trim() }.filter { it.isNotEmpty() }))
        prefs.edit().putString(KEY_ROUTINES, o.toString()).apply()
    }

    fun removeRoutine(trigger: String): Boolean {
        val o = runCatching { JSONObject(prefs.getString(KEY_ROUTINES, "{}")!!) }.getOrDefault(JSONObject())
        val k = norm(trigger); if (!o.has(k)) return false
        o.remove(k); prefs.edit().putString(KEY_ROUTINES, o.toString()).apply(); return true
    }

    /** Kullanıcı rutini ya da yerleşik "günaydın". Tetik cümlesi aynen (noktalama hariç) söylenmeli. */
    fun routineFor(utterance: String): List<String>? {
        val u = norm(utterance).replace(rx_punct, "").trim()
        val user = routines()
        user[u]?.let { return it }
        DEFAULT_ROUTINES[u]?.let { return it }
        // P1-11: küçük yazım hatası ("günaydin", "iyi geceler" → "iyi gecelr")
        val key = MemoryMatch.closestTrigger(user.keys + DEFAULT_ROUTINES.keys, u) ?: return null
        return user[key] ?: DEFAULT_ROUTINES[key]
    }

    /** Gemini'ye eklenen kısa kişisel bağlam (sadece kullanıcının kaydettikleri). */
    /** Karar 2: sadece soruyla ilgili bilgiler. */
    fun contextFor(query: String): String = MemoryMatch.relevantContext(query, facts(), aliases(), places())

    fun contextSummary(): String {
        val parts = mutableListOf<String>()
        facts().takeIf { it.isNotEmpty() }?.let { parts += "Kullanıcının kaydettiği bilgiler: " + it.joinToString("; ") }
        aliases().takeIf { it.isNotEmpty() }?.let { m -> parts += "Kişi takma adları: " + m.entries.joinToString("; ") { "${it.key} = ${it.value}" } }
        places().takeIf { it.isNotEmpty() }?.let { m -> parts += "Kayıtlı yerler: " + m.keys.joinToString(", ") }
        routines().takeIf { it.isNotEmpty() }?.let { m -> parts += "Rutinler: " + m.keys.joinToString(", ") }
        return parts.joinToString("\n")
    }

    fun clearAll() = prefs.edit().clear().apply()

    private fun norm(s: String) = TurkishText.normalize(s).trim()

    companion object {
        private const val KEY_ALIASES = "aliases"
        private const val KEY_PLACES = "places"
        private const val KEY_FACTS = "facts"
        private const val KEY_ROUTINES = "routines"
        private const val MAX_FACTS = 50
        private val rx_punct = Regex("[.,!?]")
        val DEFAULT_ROUTINES = mapOf(
            "günaydın" to listOf("hava nasıl", "bugün takvimimde ne var", "hatırlatmalarımı oku"),
        )
    }
}
