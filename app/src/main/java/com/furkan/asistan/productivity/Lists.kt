package com.furkan.asistan.productivity

import android.content.Context
import com.furkan.asistan.nlu.TurkishText
import org.json.JSONArray
import org.json.JSONObject

/** Listeler ve notlar ("alışveriş", "yapılacaklar", "notlar"). Telefonda yerel olarak saklanır. */
class ListStore(context: Context) {
    private val prefs = context.getSharedPreferences("asistan_lists", Context.MODE_PRIVATE)

    private fun load(): MutableMap<String, MutableList<String>> {
        val o = runCatching { JSONObject(prefs.getString("lists", "{}")!!) }.getOrDefault(JSONObject())
        return o.keys().asSequence().associateWith { k ->
            val a = o.getJSONArray(k); MutableList(a.length()) { a.getString(it) }
        }.toMutableMap()
    }

    private fun save(m: Map<String, List<String>>) {
        val o = JSONObject(); m.forEach { (k, v) -> o.put(k, JSONArray(v)) }
        prefs.edit().putString("lists", o.toString()).apply()
    }

    /** "alışveriş listesi", "alışverişe", "market" → "alışveriş" */
    fun key(name: String?): String {
        val n = TurkishText.normalize(name ?: "").removeSuffix(" listesi").removeSuffix(" listem").removeSuffix(" listesine").trim()
        return when {
            n.isBlank() -> "alışveriş"
            n.startsWith("alışveriş") || n.startsWith("market") || n.startsWith("bakkal") -> "alışveriş"
            n.startsWith("yapılacak") || n.startsWith("görev") || n.startsWith("iş") -> "yapılacaklar"
            n.startsWith("not") -> "notlar"
            else -> TurkishText.stripCaseSuffix(n)
        }
    }

    fun names(): List<String> = load().filterValues { it.isNotEmpty() }.keys.toList()

    fun items(list: String): List<String> = load()[key(list)] ?: emptyList()

    fun add(list: String, items: List<String>): List<String> {
        val m = load(); val k = key(list)
        val cur = m.getOrPut(k) { mutableListOf() }
        val added = items.map { it.trim() }.filter { it.isNotEmpty() && cur.none { c -> c.equals(it, true) } }
        cur += added; save(m); return added
    }

    /** Benzer öğeyi siler (yazım farkına toleranslı). Silinen öğe ya da null. */
    fun remove(list: String, item: String): String? {
        val m = load(); val k = key(list); val cur = m[k] ?: return null
        val f = TurkishText.foldForMatch(item)
        val hit = cur.firstOrNull { TurkishText.foldForMatch(it) == f }
            ?: cur.minByOrNull { TurkishText.levenshtein(TurkishText.foldForMatch(it), f) }
                ?.takeIf { TurkishText.levenshtein(TurkishText.foldForMatch(it), f) <= maxOf(1, f.length / 4) }
            ?: return null
        cur.remove(hit); save(m); return hit
    }

    /** Yalnızca birebir aynı öğe (geri alma için; benzer başka öğe silinmesin) */
    fun removeExact(list: String, item: String) { val m = load(); if (m[key(list)]?.remove(item) == true) save(m) }

    fun clear(list: String): Int {
        val m = load(); val k = key(list); val n = m[k]?.size ?: 0
        m.remove(k); save(m); return n
    }
}
