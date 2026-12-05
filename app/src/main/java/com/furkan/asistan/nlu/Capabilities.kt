package com.furkan.asistan.nlu

/** "Ne yapabilirsin?" sorusu: asistanın yeteneklerini tanıtır. Android'e bağlı değil (test edilebilir). */
object Capabilities {

    data class Group(val key: String, val title: String, val examples: List<String>)

    val GROUPS = listOf(
        Group("phone", "Arama ve mesaj", listOf("Annemi ara", "Ahmet'e WhatsApp'tan geliyorum yaz", "Son mesajları oku")),
        Group("music", "Müzik ve medya", listOf("Spotify'dan Tarkan çal", "Durdur / sonraki şarkı", "Sesi yüzde 50 yap")),
        Group("time", "Alarm ve hatırlatma", listOf("Yarın 7'ye alarm kur", "10 dakika sonra keki hatırlat", "Alarmı kapat")),
        Group("lists", "Liste, not, takvim", listOf("Alışveriş listesine süt ekle", "Not al: …", "Bugün takvimimde ne var")),
        Group("info", "Bilgi", listOf("Bursa'da hava nasıl", "Haberleri oku", "Dolar kaç / maç kaç kaç")),
        Group("device", "Telefon kontrolü", listOf("Feneri aç", "Parlaklığı artır", "Kamerayı aç / pil kaç")),
        Group("memory", "Hafıza ve rutinler", listOf("Bunu hatırla: …", "Annem rehberdeki Ayşe", "İyi geceler dediğimde alarmı 7'ye kur")),
        Group("chat", "Sohbet", listOf("Bana fıkra anlat", "Bir tarif öner", "Merak ettiğin her şeyi sor")),
    )

    const val SPOKEN = "Seni arayabilir, mesaj yazıp okuyabilirim. Müzik çalarım, alarm ve hatırlatma kurarım. " +
        "Liste, not ve takvimini tutarım; hava durumu, haberler ve güncel bilgileri söylerim. " +
        "Feneri, sesi, parlaklığı ayarlarım, söylediklerini hatırlar ve rutinler kurarım. Bir de sohbet ederim. Örnekleri ekranda gösterdim."

    private val PHRASES = listOf(
        "ne yapabilirsin", "neler yapabilirsin", "ne yapabiliyorsun", "neler yapabiliyorsun", "ne yapabilirim",
        "neler yapabilirim", "yeteneklerin neler", "yeteneklerin ne", "ne işe yararsın", "ne işe yarıyorsun",
        "yardım", "komutlar", "komutlar neler", "hangi komutlar var", "neler biliyorsun", "sen neler yaparsın",
        "neler yaparsın", "ne yaparsın", "özelliklerin neler", "neleri yapabilirsin",
    )

    fun isHelpRequest(text: String): Boolean {
        val t = TurkishText.normalize(text).replace(Regex("[?!.,]"), " ").replace(Regex("\\s+"), " ").trim()
            .removePrefix("asistan ").removeSuffix(" asistan").removePrefix("yakamoz ").removeSuffix(" yakamoz").removePrefix("hey ").trim()
        if (t.isEmpty() || t.length > 40) return false
        return PHRASES.any { SmallTalk.closeEnough(t, TurkishText.normalize(it)) }
    }
}
