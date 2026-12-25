package com.furkan.asistan.nlu

/**
 * Sesli okunacak metni hazırlar: emoji, markdown ve bağlantılar okunmaz ("Ayşem 🧡" → "Ayşem"),
 * simgeler kelimeye çevrilir ("%50" → "yüzde 50", "18°" → "18 derece"). Ekranda metin olduğu gibi kalır.
 */
object SpeechText {
    fun clean(text: String): String {
        var s = text.replace(URL, "bağlantı").replace(MD_LINK, "$1")
        s = s.replace(BULLET, "").replace(MARKS, "")
        s = buildString(s.length) {
            var i = 0
            while (i < s.length) {
                val cp = s.codePointAt(i); val n = Character.charCount(cp)
                if (!isEmoji(cp)) appendCodePoint(cp)
                i += n
            }
        }
        return s.replace(PERCENT_PRE, "yüzde $1").replace(PERCENT_POST, "yüzde $1")
            .replace(DEGREE, " derece").replace("₺", " lira ").replace(TL, "$1 lira")
            .replace(SPACE_PUNCT, "$1").replace(SPACES, " ").trim()
    }

    private fun isEmoji(cp: Int): Boolean =
        cp in 0x1F000..0x1FAFF || cp in 0x2600..0x27BF || cp in 0x2B00..0x2BFF || cp in 0xFE00..0xFE0F ||
            cp == 0x200D || cp == 0x20E3 || cp in 0x1F1E6..0x1F1FF || cp in 0xE0020..0xE007F || cp in 0x2190..0x21FF

    private val URL = Regex("https?://\\S+")
    private val MD_LINK = Regex("\\[([^\\]]+)]\\([^)]*\\)")
    private val BULLET = Regex("(?m)^\\s*(?:[-*•]\\s+|#{1,6}\\s+)")
    private val MARKS = Regex("\\*{1,3}|`+|_{2,}|~~")
    private val PERCENT_PRE = Regex("%\\s?(\\d+(?:[.,]\\d+)?)")
    private val PERCENT_POST = Regex("(\\d+(?:[.,]\\d+)?)\\s?%")
    private val DEGREE = Regex("\\s?°\\s?C?(?![a-zçğıöşü])")
    private val TL = Regex("(\\d)\\s?TL\\b")
    private val SPACE_PUNCT = Regex("\\s+([,.!?;:])")
    private val SPACES = Regex("\\s+")
}
