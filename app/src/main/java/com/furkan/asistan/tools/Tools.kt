package com.furkan.asistan.tools

import org.json.JSONArray
import org.json.JSONObject

/** SECURITY.md §2 */
enum class RiskLevel { SAFE, CONFIRM, BLOCKED }

data class ToolCall(val name: String, val args: Map<String, Any?> = emptyMap())

/** code: P1-6 — NOT_FOUND ise (isim çözülemedi) yerel sonuç yerine Gemini'ye sorulabilir. */
/** card: arayüzde zengin kart için yapılandırılmış veri (hava, müzik); sesli cevap message'dır. */
/**
 * choices: aynı ada uyan kişiler; kullanıcı bir sonraki cümlede birini seçer ("ikincisi", "kaplan olan").
 * ask: eksik bilgi sorusu ("Ev adresini söyle"); bir sonraki cümle cevap sayılır ve run çalışır.
 */
data class ToolResult(
    val success: Boolean, val message: String, val code: Code = Code.OK, val card: Map<String, String>? = null,
    val choices: List<String>? = null, val ask: Ask? = null,
) {
    enum class Code { OK, NOT_FOUND, NEEDS_PERMISSION, FAILED }
}

class Ask(val handsOff: Boolean = false, val run: (String) -> ToolResult)

/** RiskLevel.CONFIRM araçlar önce hazırlanır, kullanıcı "evet" derse çalıştırılır (SECURITY.md §2). */
sealed class Prepared {
    data class Ready(val question: String, val run: () -> ToolResult) : Prepared()
    data class Fail(val result: ToolResult) : Prepared()
}

data class ToolParam(
    val name: String,
    val type: String, // "string" | "integer" | "boolean"
    val description: String,
    val required: Boolean = true,
    val enumValues: List<String>? = null,
)

data class ToolSpec(
    val name: String,
    val description: String,
    val params: List<ToolParam>,
    val risk: RiskLevel = RiskLevel.SAFE,
    val needsNetwork: Boolean = false,
)

/** Tüm araçların tek kaynağı. Hem yerel ayrıştırıcı hem Gemini bu listeyi kullanır. */
object ToolCatalog {

    val all: List<ToolSpec> = listOf(
        ToolSpec(
            "summarize_notifications", "Telefondaki bekleyen bildirimleri uygulamaya göre kısaca özetler (kimden mesaj var, hangi uygulamadan ne geldi). Mesaj içeriği için read_messages kullan.",
            emptyList()
        ),
        ToolSpec(
            "call_contact", "Rehberdeki bir kişiyi telefonla arar.",
            listOf(ToolParam("contact_name", "string", "Aranacak kişinin rehberdeki adı"))
        ),
        ToolSpec(
            "set_volume", "Medya ses seviyesini değiştirir.",
            listOf(
                ToolParam(
                    "action", "string", "up: artır, down: azalt, mute: sessize al, max: en yükseğe, set: belirli seviye",
                    enumValues = listOf("up", "down", "mute", "max", "set")
                ),
                ToolParam("level", "integer", "action=set ise 0-100 arası seviye", required = false),
            )
        ),
        ToolSpec(
            "toggle_flashlight", "Feneri açar veya kapatır.",
            listOf(ToolParam("on", "boolean", "true: aç, false: kapat"))
        ),
        ToolSpec(
            "set_brightness", "Ekran parlaklığını 0-100 arasında ayarlar.",
            listOf(ToolParam("level", "integer", "0-100 arası parlaklık"))
        ),
        ToolSpec(
            "set_alarm", "Alarm kurar. Saat için hour+minute, 'yarım saat sonra uyandır' gibi isteklerde in_minutes ver. Birden çok alarm için birden çok kez çağır.",
            listOf(
                ToolParam("hour", "integer", "Saat (0-23)", required = false),
                ToolParam("minute", "integer", "Dakika (0-59)", required = false),
                ToolParam("in_minutes", "integer", "Şu andan kaç dakika sonra", required = false),
                ToolParam("day", "string", "Hangi gün; söylenmediyse boş (ilk uygun zaman)", required = false,
                    enumValues = listOf("today", "tomorrow", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")),
                ToolParam("repeat", "string", "Tekrar: daily (her gün), weekdays (hafta içi), weekend (hafta sonu), weekly (her hafta 'day' günü); tek seferlikse boş", required = false,
                    enumValues = listOf("daily", "weekdays", "weekend", "weekly")),
                ToolParam("label", "string", "Alarm etiketi", required = false),
            )
        ),
        ToolSpec(
            "cancel_alarm", "Çalan ya da kurulu bir alarmı kapatır/iptal eder. Saat verilmezse çalan, yoksa sıradaki alarm. Hepsi için all=true.",
            listOf(
                ToolParam("all", "boolean", "Bütün alarmlar", required = false),
                ToolParam("hour", "integer", "İptal edilecek alarmın saati (0-23)", required = false),
                ToolParam("minute", "integer", "Dakika (0-59)", required = false),
            )
        ),
        ToolSpec("show_alarms", "Kurulu alarmları söyler ve gösterir.", emptyList()),
        ToolSpec("snooze_alarm", "Şu an çalan alarmı erteler.", listOf(ToolParam("minutes", "integer", "Kaç dakika (varsayılan 10)", required = false))),
        ToolSpec("cancel_timer", "Çalışan zamanlayıcıyı iptal eder.", emptyList()),
        ToolSpec(
            "start_timer", "Zamanlayıcı (geri sayım) başlatır.",
            listOf(ToolParam("seconds", "integer", "Toplam süre saniye cinsinden"))
        ),
        ToolSpec(
            "open_app", "Telefondaki bir uygulamayı adıyla açar.",
            listOf(ToolParam("app_name", "string", "Uygulamanın adı, örn. Spotify, Kamera"))
        ),
        ToolSpec(
            "send_whatsapp_message", "Rehberdeki bir kişiye WhatsApp mesajı gönderir. Kullanıcıdan sesli onay alınır.",
            listOf(
                ToolParam("contact_name", "string", "Kişinin adı, kullanıcının söylediği gibi: yalnızca hâl ekini at, iyelik ekini SİLME (\"Ayşeme\" → \"Ayşem\", \"anneme\" → \"annem\", \"Ahmet'e\" → \"Ahmet\"). Rehberde öyle kayıtlı olabilir."),
                ToolParam("message", "string", "Gönderilecek mesaj metni, kullanıcının söylediği gibi"),
            ),
            risk = RiskLevel.CONFIRM,
        ),
        ToolSpec(
            "read_messages", "Son 2 saatte gelen WhatsApp/SMS mesajlarını okur. Kişi verilirse sadece ondan gelenler.",
            listOf(
                ToolParam("from", "string", "Gönderen kişi adı veya takma adı; boş = herkes", required = false),
                ToolParam("app", "string", "Uygulama", required = false, enumValues = listOf("whatsapp", "sms")),
            )
        ),
        ToolSpec(
            "reply_message", "Gelen bir mesaja bildirim üzerinden yanıt verir. Kullanıcıdan sesli onay alınır.",
            listOf(
                ToolParam("to", "string", "Yanıtlanacak kişi; boş = son mesajı gönderen", required = false),
                ToolParam("message", "string", "Yanıt metni"),
            ),
            risk = RiskLevel.CONFIRM,
        ),
        ToolSpec(
            "media_control", "Çalan müziği/videoyu kontrol eder.",
            listOf(ToolParam("action", "string", "İşlem", enumValues = listOf("play", "pause", "next", "previous")))
        ),
        ToolSpec(
            "play_music", "Spotify'da şarkı, sanatçı, tür veya çalma listesi çalar. Sorgu boşsa Spotify'ı açıp çalmaya devam eder. Sorguya 'spotify' kelimesini ve çal/aç gibi fiilleri koyma; sadece sanatçı/şarkı adı (örn. 'tarkan').",
            listOf(ToolParam("query", "string", "Şarkı/sanatçı/tür/liste adı", required = false))
        ),
        ToolSpec(
            "search_youtube", "YouTube'da arama yapar ve sonuçları açar.",
            listOf(ToolParam("query", "string", "Arama ifadesi"))
        ),
        ToolSpec(
            "start_navigation", "Google Haritalar'da yol tarifi başlatır. 'ev', 'iş' gibi kayıtlı yerler kullanılabilir.",
            listOf(ToolParam("destination", "string", "Adres, yer adı veya kayıtlı yer (ev, iş)"))
        ),
        ToolSpec(
            "set_contact_alias", "Bir takma adı rehberdeki kişiye bağlar. Örn: 'annem' → 'Ayşe Yılmaz'.",
            listOf(
                ToolParam("alias", "string", "Takma ad: annem, eşim, babam…"),
                ToolParam("contact_name", "string", "Rehberdeki kişi adı"),
            )
        ),
        ToolSpec(
            "set_place", "Bir yeri kaydeder (ev, iş vb.) ki 'eve git' gibi komutlarda kullanılsın.",
            listOf(
                ToolParam("name", "string", "Yer adı: ev, iş, okul…"),
                ToolParam("address", "string", "Açık adres veya haritada aranabilir yer adı"),
            )
        ),
        ToolSpec(
            "set_reminder", "Belirli bir zamanda sesli hatırlatma kurar. Ya 'at' (tarih-saat) ya da 'in_minutes' ver.",
            listOf(
                ToolParam("text", "string", "Neyin hatırlatılacağı, kısa (örn. 'ilacını iç')"),
                ToolParam("at", "string", "Yerel tarih-saat, biçim YYYY-MM-DDTHH:MM", required = false),
                ToolParam("in_minutes", "integer", "Şu andan kaç dakika sonra", required = false),
                ToolParam("repeat", "string", "Tekrar: daily (her gün), weekdays (hafta içi), weekly (her hafta aynı gün); tek seferlikse boş", required = false, enumValues = listOf("daily", "weekdays", "weekly")),
            )
        ),
        ToolSpec("undo_last", "Asistanın yaptığı son işlemi geri alır (liste, not, hatırlatma, ses, parlaklık, hafıza).", emptyList()),
        ToolSpec("list_reminders", "Kurulu hatırlatmaları sayar ve okur.", emptyList()),
        ToolSpec(
            "cancel_reminder", "Bir hatırlatmayı iptal eder. Metin verilmezse sıradaki hatırlatma.",
            listOf(ToolParam("text", "string", "Hatırlatmanın içeriğinden bir kelime", required = false))
        ),
        ToolSpec(
            "add_to_list", "Bir listeye (alışveriş, yapılacaklar veya başka) öğe ekler.",
            listOf(
                ToolParam("list", "string", "Liste adı: alışveriş, yapılacaklar…"),
                ToolParam("items", "string", "Eklenecek öğeler, virgülle ayrılmış"),
            )
        ),
        ToolSpec(
            "read_list", "Bir listenin içeriğini okur. Liste adı yoksa tüm listelerin adlarını söyler.",
            listOf(ToolParam("list", "string", "Liste adı", required = false))
        ),
        ToolSpec(
            "remove_from_list", "Listeden bir öğeyi siler.",
            listOf(ToolParam("list", "string", "Liste adı"), ToolParam("item", "string", "Silinecek öğe"))
        ),
        ToolSpec(
            "clear_list", "Bir listenin tamamını siler. Kullanıcıdan sesli onay alınır.",
            listOf(ToolParam("list", "string", "Liste adı")),
            risk = RiskLevel.CONFIRM,
        ),
        ToolSpec(
            "add_note", "Kısa bir not kaydeder.",
            listOf(ToolParam("text", "string", "Not metni, kullanıcının söylediği gibi"))
        ),
        ToolSpec("read_notes", "Kaydedilmiş notları okur.", emptyList()),
        ToolSpec(
            "read_calendar", "Telefon takvimindeki etkinlikleri okur.",
            listOf(ToolParam("date", "string", "Gün: YYYY-MM-DD; boş = bugün", required = false))
        ),
        ToolSpec(
            "add_calendar_event", "Telefon takvimine etkinlik ekler.",
            listOf(
                ToolParam("title", "string", "Etkinlik adı"),
                ToolParam("start", "string", "Başlangıç, yerel tarih-saat YYYY-MM-DDTHH:MM"),
                ToolParam("duration_minutes", "integer", "Süre dakika (varsayılan 60)", required = false),
            )
        ),
        ToolSpec(
            "get_weather", "Hava durumunu söyler (bugün veya önümüzdeki 6 gün).",
            listOf(
                ToolParam("city", "string", "Şehir/ilçe; boş = kullanıcının şehri", required = false),
                ToolParam("day_offset", "integer", "0 bugün, 1 yarın … 6", required = false),
            )
        ),
        ToolSpec(
            "get_news", "Güncel haber başlıklarını okur (Google Haberler, Türkiye).",
            listOf(ToolParam("topic", "string", "Konu (ekonomi, spor, bir kişi/olay…); boş = gündem", required = false))
        ),
        ToolSpec(
            "remember_fact", "Kullanıcının açıkça 'hatırla/aklında tut' dediği kişisel bir bilgiyi kalıcı kaydeder. Kendi çıkarımını kaydetme.",
            listOf(ToolParam("fact", "string", "Bilgi, tek cümle, kullanıcının ifadesiyle (örn. 'Kızımın doğum günü 12 Mart')"))
        ),
        ToolSpec(
            "forget_fact", "Kayıtlı kişisel bilgilerden bir konuyu siler.",
            listOf(ToolParam("topic", "string", "Silinecek bilginin içinden bir kelime"))
        ),
        ToolSpec("list_memory", "Asistanın hatırladığı her şeyi söyler: bilgiler, takma adlar, yerler, rutinler.", emptyList()),
        ToolSpec(
            "create_routine", "Bir tetik cümlesi söylendiğinde VEYA bir olay olduğunda (trigger: 'kulaklık takılınca', 'şarja takılınca', 'arabaya binince') sırayla çalışacak komut listesi (rutin) oluşturur. Ayrıca sırayla çalışacak komut listesi (rutin) oluşturur. Örn: 'iyi geceler' → alarmı 7'ye kur; sesi kıs.",
            listOf(
                ToolParam("trigger", "string", "Tetik cümlesi, kısa (örn. 'iyi geceler', 'eve geldim')"),
                ToolParam("steps", "string", "Sırayla çalışacak sesli komutlar, noktalı virgülle ayrılmış; her biri kullanıcının söyleyeceği gibi kısa Türkçe komut"),
            )
        ),
        ToolSpec(
            "delete_routine", "Bir rutini siler.",
            listOf(ToolParam("trigger", "string", "Rutinin tetik cümlesi"))
        ),
        ToolSpec(
            "web_search", "Güncel bilgiyi internette arar (maç skoru, döviz/altın, son olaylar, bugünkü durum) ve kısa cevap döndürür.",
            listOf(ToolParam("query", "string", "Arama sorusu, Türkçe, açık ve tam (örn. 'Fenerbahçe son maç skoru')"))
        ),
        ToolSpec("get_battery", "Pil yüzdesini ve şarj durumunu söyler.", emptyList()),
        ToolSpec("get_time", "Şu anki saati ve tarihi söyler.", emptyList()),
        ToolSpec(
            "open_settings_panel", "Wi-Fi, Bluetooth veya internet ayar panelini açar (doğrudan açıp kapatmak mümkün değil).",
            listOf(ToolParam("panel", "string", "Açılacak panel", enumValues = listOf("wifi", "bluetooth", "internet")))
        ),
    )

    private val byName = all.associateBy { it.name }

    fun get(name: String): ToolSpec? = byName[name]

    /** Gemini `functionDeclarations` dizisi. BLOCKED araçlar hiç gönderilmez. */
    fun toGeminiDeclarations(): JSONArray {
        val arr = JSONArray()
        all.filter { it.risk != RiskLevel.BLOCKED }.forEach { spec ->
            val fn = JSONObject()
                .put("name", spec.name)
                .put("description", spec.description)
            if (spec.params.isNotEmpty()) {
                val props = JSONObject()
                val required = JSONArray()
                spec.params.forEach { p ->
                    val schema = JSONObject().put("type", p.type).put("description", p.description)
                    p.enumValues?.let { schema.put("enum", JSONArray(it)) }
                    props.put(p.name, schema)
                    if (p.required) required.put(p.name)
                }
                fn.put("parameters", JSONObject().put("type", "object").put("properties", props).put("required", required))
            }
            arr.put(fn)
        }
        return arr
    }

    /** Şema doğrulaması: bilinmeyen araç veya eksik zorunlu parametre reddedilir. */
    fun validate(call: ToolCall): String? {
        val spec = get(call.name) ?: return "Bilinmeyen işlem: ${call.name}"
        if (spec.risk == RiskLevel.BLOCKED) return "Bu işlemi güvenlik nedeniyle yapamıyorum."
        spec.params.filter { it.required }.forEach { p ->
            if (call.args[p.name] == null) return "Eksik bilgi: ${p.name}"
        }
        return null
    }
}
