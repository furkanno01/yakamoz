package com.furkan.asistan.integration

import com.furkan.asistan.nlu.TurkishText

/**
 * Bildirim mesajlarında kişi eşleştirme ve yanıt hedefi seçimi (REVIEW P0-7). Android'e bağlı değil.
 * Eskiden alt dize eşleşmesi vardı: "ali" → "Kalinli Alper", "Natali" de eşleşiyordu.
 */
object MessageMatch {

    /** Her sorgu kelimesi, gönderen adındaki bir kelimeye eşit ya da (en az 3 harfse) o kelimenin başı olmalı. */
    fun senderMatches(sender: String, query: String): Boolean {
        val words = TurkishText.foldForMatch(sender).split(' ').filter { it.isNotBlank() }
        val qs = TurkishText.foldForMatch(query.substringBefore('\'')).split(' ').filter { it.isNotBlank() }
        if (qs.isEmpty()) return true
        return qs.all { q -> words.any { w -> w == q || (q.length >= 3 && w.startsWith(q)) } }
    }

    sealed class Pick<out T> {
        data class Single<T>(val item: T) : Pick<T>()
        data class Ambiguous(val names: List<String>) : Pick<Nothing>()
        object None : Pick<Nothing>()
    }

    /**
     * items: yanıtlanabilir, sorguya uyan mesajlar (en yeni önce).
     * - Grup mesajı yalnızca sorgu grubun adını da içeriyorsa hedef olabilir (yoksa "Ali" yazınca aile grubuna gitmesin).
     * - Farklı birden çok kişi/sohbet kalırsa tahmin edilmez: Ambiguous.
     */
    fun <T> chooseReplyTarget(
        items: List<T>,
        query: String?,
        sender: (T) -> String,
        conversation: (T) -> String?,
        isGroup: (T) -> Boolean,
    ): Pick<T> {
        val eligible = items.filter { m ->
            !isGroup(m) || (query != null && conversation(m)?.let { c -> senderMatches(c, query) } == true)
        }
        if (eligible.isEmpty()) return Pick.None
        val names = eligible.map { m -> if (isGroup(m)) (conversation(m) ?: sender(m)) else sender(m) }.distinct()
        if (names.size > 1) return Pick.Ambiguous(names.take(4))
        return Pick.Single(eligible.first())
    }
}
