package com.furkan.asistan.nlu

/** Onay sorusuna verilen sözlü cevap: evet / hayır / belirsiz. Android'e bağlı değil (birim testli). */
object YesNo {
    private val NO = Regex("(?:^|\\s)(hayır|hayir|iptal|iptal et|vazgeç|vazgeçtim|vazgec|gönderme|yapma|arama|kaydetme|silme|kurma|istemiyorum|dur|bekle|yok|olmaz|boşver|kalsın)(?:\\s|$)")
    private val YES = Regex("(?:^|\\s)(evet|gönder|tamam|olur|onaylıyorum|onayla|yaz|ara|doğru|aynen|he|peki|tabii|tabi|yap|kesinlikle)(?:\\s|$)")
    /** P0-3: onay cümlesinde düzeltme varsa ("evet ama geldim yaz") onay sayılmaz */
    private val CORRECTION = Regex("(?:^|\\s)(ama|fakat|yalnız|yerine|değil|degil|düzelt|değiştir|degistir|şöyle|şunu|başka|yanlış|yanlis)(?:\\s|$)")
    /** Cümle SADECE onay kelimelerinden oluşmalı */
    private val YES_ONLY = Regex("^(?:(?:evet|evt|eved|gönder|gönderebilirsin|yolla|tamam|tamamdır|olur|onaylıyorum|onayla|onay|doğru|aynen|aynen öyle|peki|tabii ki|tabii|tabi ki|tabi|kesinlikle|lütfen|yap|yapabilirsin|ara|yaz|he|hı hı|hıhı|okey|ok|kaydet|kayıt et|kaydedebilirsin|ekle|kur|başlat|aç|sil|çal|oku|devam|devam et|olsun|öyle olsun|öyle|onu|bunu|mesajı|hemen|şimdi|yakamoz|hadi)\\s*)+$")
    /** Tek başına onay sayılmayan yardımcı kelimeler ("onu", "hemen") */
    private val ONLY_FILLER = Regex("^(?:(?:onu|bunu|mesajı|hemen|şimdi|yakamoz|hadi|lütfen|öyle)\\s*)+$")

    /** true = evet, false = hayır, null = belirsiz (yeni komut olabilir; bekleyen işlem yapılmaz) */
    fun classify(text: String): Boolean? {
        val t = TurkishText.normalize(text).replace(",", " ").replace(Regex("\\s+"), " ").trim()
        if (t.isEmpty() || t.split(' ').size > 5) return null
        val hasNo = NO.containsMatchIn(t)
        val hasYes = YES.containsMatchIn(t)
        if (hasNo && !hasYes) return false
        if (CORRECTION.containsMatchIn(t)) return null
        if (hasNo) return false // "yok yok gönder": karışık → güvenli taraf, iptal
        if (ONLY_FILLER.matches(t)) return null
        return if (YES_ONLY.matches(t)) true else null
    }
}
