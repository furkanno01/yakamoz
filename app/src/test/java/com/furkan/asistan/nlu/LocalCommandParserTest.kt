package com.furkan.asistan.nlu

import com.furkan.asistan.Assistant
import com.furkan.asistan.conversation.OnceCallback
import com.furkan.asistan.gemini.GeminiClient
import com.furkan.asistan.integration.AlarmTimeMatcher
import com.furkan.asistan.integration.MessageMatch
import com.furkan.asistan.memory.MemoryMatch
import com.furkan.asistan.tools.LogMask
import com.furkan.asistan.tools.Origin
import com.furkan.asistan.tools.RiskLevel
import com.furkan.asistan.tools.ToolCall
import com.furkan.asistan.tools.ToolCatalog
import com.furkan.asistan.tools.ToolPolicy
import com.furkan.asistan.tools.ToolResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class LocalCommandParserTest {

    private val p = LocalCommandParser()

    private fun one(text: String): ToolCall {
        val r = p.parse(text)
        assertTrue("tam eşleşmedi: '$text' -> $r", r.fullyMatched)
        assertEquals("tek komut beklenirdi: '$text' -> $r", 1, r.calls.size)
        return r.calls.single()
    }

    @Test fun arama() {
        assertEquals(ToolCall("call_contact", mapOf("contact_name" to "ahmet")), one("Ahmet'i ara"))
        assertEquals("annem", one("annemi ara").args["contact_name"])
        assertEquals("mehmet yılmaz", one("Mehmet Yılmaz'ı arar mısın").args["contact_name"])
    }

    @Test fun youtubeAramasiTelefonAramasiDegil() {
        val r = p.parse("youtube'da yapay zeka haberlerini ara")
        assertTrue(r.calls.none { it.name == "call_contact" })
    }

    @Test fun evetHayir() {
        assertEquals(true, com.furkan.asistan.Assistant.classifyYesNo("evet gönder"))
        assertEquals(true, com.furkan.asistan.Assistant.classifyYesNo("Tamam"))
        assertEquals(false, com.furkan.asistan.Assistant.classifyYesNo("hayır gönderme"))
        assertEquals(false, com.furkan.asistan.Assistant.classifyYesNo("vazgeç"))
        assertEquals(null, com.furkan.asistan.Assistant.classifyYesNo("feneri aç"))
    }

    @Test fun ses() {
        assertEquals("up", one("sesi aç").args["action"])
        assertEquals("up", one("Sesini biraz yükselt").args["action"])
        assertEquals("down", one("sesi kıs").args["action"])
        assertEquals("mute", one("sessize al").args["action"])
        assertEquals(mapOf("action" to "set", "level" to 50), one("sesi yüzde 50 yap").args)
    }

    @Test fun fener() {
        assertEquals(true, one("feneri aç").args["on"])
        assertEquals(false, one("feneri kapat").args["on"])
    }

    @Test fun alarm() {
        assertEquals(mapOf("hour" to 7, "minute" to 0, "day" to "tomorrow"), one("yarın 7'de alarm kur").args)
        assertEquals(mapOf("hour" to 7, "minute" to 30), one("yedi buçukta alarm kur").args)
        assertEquals(mapOf("hour" to 6, "minute" to 45), one("alarm kur 6:45").args)
        assertEquals(mapOf("hour" to 20, "minute" to 0), one("akşam sekizde beni uyandır").args)
    }

    @Test fun alarmIptalKurmakDegil() {
        assertEquals(ToolCall("cancel_alarm", mapOf("hour" to 7, "minute" to 0)), one("7 alarmını kapat"))
        assertEquals(ToolCall("cancel_alarm", mapOf("hour" to 7, "minute" to 30)), one("yedi buçuk alarmını iptal et"))
        assertEquals(ToolCall("cancel_alarm"), one("alarmı kapat"))
        assertEquals("cancel_alarm", one("sabah 6 alarmını sil").name)
        assertEquals(ToolCall("show_alarms"), one("alarmları göster"))
        assertEquals(ToolCall("cancel_timer"), one("zamanlayıcıyı iptal et"))
    }

    @Test fun medya() {
        assertEquals(ToolCall("media_control", mapOf("action" to "next")), one("şarkıyı değiştir"))
        assertEquals(ToolCall("media_control", mapOf("action" to "next")), one("sonraki şarkı"))
        assertEquals(ToolCall("media_control", mapOf("action" to "pause")), one("müziği durdur"))
        assertEquals(ToolCall("play_music"), one("müziği aç"))
        assertEquals(ToolCall("play_music", mapOf("query" to "tarkan")), one("spotify'dan tarkan çal"))
        assertEquals(ToolCall("play_music"), one("spotify müzik başlat"))
        assertEquals(ToolCall("media_control", mapOf("action" to "pause")), one("durdur"))
        assertEquals(ToolCall("media_control", mapOf("action" to "play")), one("başlat"))
        assertEquals(ToolCall("media_control", mapOf("action" to "next")), one("sonraki müzik"))
        assertEquals(ToolCall("media_control", mapOf("action" to "next")), one("müziği değiştir"))
        assertEquals(ToolCall("media_control", mapOf("action" to "previous")), one("önceki şarkı"))
        assertEquals(ToolCall("play_music"), one("spotyfy müzik başlat"))
        assertEquals(ToolCall("play_music", mapOf("query" to "tarkan")), one("spotfy tarkan çal"))
        assertEquals(ToolCall("play_music", mapOf("query" to "tarkan")), one("sipotifaydan tarkan çal"))
        assertEquals("open_app", one("vatsapı aç").name)
        assertEquals("whatsapp", one("vatsapı aç").args["app_name"])
        assertEquals("telefonu", com.furkan.asistan.nlu.TurkishText.fixBrandWords("telefonu"))
        assertEquals("yoktur", com.furkan.asistan.nlu.TurkishText.fixBrandWords("yoktur"))
        assertEquals(ToolCall("play_music"), one("Spotify'da müzik aç"))
        assertEquals(ToolCall("play_music", mapOf("query" to "tarkan")), one("spotify tarkan"))
        assertEquals(ToolCall("play_music", mapOf("query" to "tarkan")), one("spotify tarkan çal"))
        assertEquals(ToolCall("play_music", mapOf("query" to "tarkan")), one("Spotify'dan Tarkan şarkısını aç"))
        assertEquals(ToolCall("play_music", mapOf("query" to "sezen aksu")), one("sezen aksu dinlemek istiyorum"))
        assertEquals(ToolCall("play_music", mapOf("query" to "rock")), one("rock müzik çal"))
        assertEquals("set_volume", one("müziğin sesini aç").name)
        assertEquals("open_app", one("spotify'ı aç").name)
    }

    @Test fun navigasyonVeYoutube() {
        assertEquals(ToolCall("start_navigation", mapOf("destination" to "eve")), one("eve git"))
        assertEquals("start_navigation", one("taksim için yol tarifi al").name)
        assertEquals(ToolCall("search_youtube", mapOf("query" to "yapay zeka haberlerini")), one("youtube'da yapay zeka haberlerini ara"))
    }

    @Test fun zamanlayici() {
        assertEquals(300, one("5 dakikalık zamanlayıcı kur").args["seconds"])
        assertEquals(1800, one("yarım saatlik zamanlayıcı kur").args["seconds"])
        assertEquals(90, one("bir buçuk dakika zamanlayıcı").args["seconds"])
    }

    @Test fun uygulama() {
        assertEquals("spotify", one("Spotify'ı aç").args["app_name"])
        assertEquals("kamera", one("kamerayı aç").args["app_name"])
        assertEquals("whatsapp", one("whatsapp aç").args["app_name"])
    }

    @Test fun bilgi() {
        assertEquals("get_battery", one("pil durumu ne").name)
        assertEquals("get_battery", one("şarjım yüzde kaç").name)
        assertEquals("get_time", one("saat kaç").name)
    }

    @Test fun panel() {
        assertEquals("wifi", one("wifi'yi aç").args["panel"])
        assertEquals("bluetooth", one("bluetooth'u kapat").args["panel"])
    }

    @Test fun cokluKomut() {
        val r = p.parse("Feneri aç ve sesi kıs")
        assertTrue(r.fullyMatched)
        assertEquals(listOf("toggle_flashlight", "set_volume"), r.calls.map { it.name })
    }

    @Test fun anlasilmayanKisimRaporlanir() {
        val r = p.parse("feneri aç ve bana bir fıkra anlat")
        assertEquals(listOf("toggle_flashlight"), r.calls.map { it.name })
        assertEquals(1, r.unmatched.size)
    }

    // ---- Phase 3b ----
    @Test fun listeler() {
        assertEquals(ToolCall("add_to_list", mapOf("list" to "alışveriş", "items" to "süt ve ekmek")), one("alışveriş listesine süt ve ekmek ekle"))
        assertEquals("read_list", one("alışveriş listemi oku").name)
        assertEquals("alışveriş", one("alışveriş listemde ne var").args["list"])
        assertEquals(ToolCall("remove_from_list", mapOf("list" to "alışveriş", "item" to "süt")), one("alışveriş listesinden sütü sil"))
    }

    @Test fun notlar() {
        assertEquals(ToolCall("add_note", mapOf("text" to "araba sigortası cuma bitiyor")), one("not al araba sigortası cuma bitiyor"))
        assertEquals(ToolCall("add_note", mapOf("text" to "kapıyı tamir et")), one("kapıyı tamir et diye not al"))
        assertEquals(ToolCall("read_notes"), one("notlarımı oku"))
    }

    @Test fun hatirlatma() {
        assertEquals(ToolCall("set_reminder", mapOf("text" to "çamaşırı", "in_minutes" to 10)), one("10 dakika sonra bana çamaşırı hatırlat"))
        assertEquals(ToolCall("set_reminder", mapOf("text" to "ilacımı içmek", "in_minutes" to 120)), one("iki saat sonra ilacımı içmeyi hatırlat"))
        assertEquals(ToolCall("list_reminders"), one("hatırlatmalarımı oku"))
        // saatli olanlar artık yerelde (P1-9): bkz. saatliHatirlatma
        assertEquals("set_reminder", p.parse("yarın sabah 9'da toplantıyı hatırlat").calls.single().name)
    }

    @Test fun hava() {
        assertEquals(ToolCall("get_weather", mapOf("day_offset" to 0)), one("hava nasıl"))
        assertEquals(ToolCall("get_weather", mapOf("day_offset" to 1)), one("yarın hava nasıl olacak"))
        assertEquals(ToolCall("get_weather", mapOf("day_offset" to 0, "city" to "istanbul")), one("İstanbul'da hava nasıl"))
        assertEquals(ToolCall("get_weather", mapOf("day_offset" to 1)), one("yarın yağmur yağacak mı"))
    }

    @Test fun haberVeTakvim() {
        assertEquals(ToolCall("get_news"), one("haberleri oku"))
        assertEquals(ToolCall("get_news", mapOf("topic" to "ekonomi")), one("ekonomi haberleri"))
        assertEquals("read_calendar", one("bugün takvimimde ne var").name)
        assertEquals("read_calendar", one("yarınki programım").name)
    }

    @Test fun youtubeVeHatirlatmaEk() {
        assertEquals(ToolCall("search_youtube", mapOf("query" to "mabel matiz fırtınadayım")), one("mabel matiz fırtınadayım youtub"))
        assertEquals(ToolCall("search_youtube", mapOf("query" to "kedi videoları")), one("youtube'da kedi videoları aç"))
        assertEquals(ToolCall("set_reminder", mapOf("text" to "kek", "in_minutes" to 10)), one("10 dakika sonra kek hatırlatması"))
        assertEquals(ToolCall("cancel_reminder"), one("hatırlatmayı kapat"))
        assertEquals(ToolCall("cancel_reminder", mapOf("text" to "kek")), one("kek hatırlatmasını iptal et"))
    }

    @Test fun phase4Hafiza() {
        assertEquals(ToolCall("add_note", mapOf("text" to "kalem alıncak")), one("kalem alıncak not al"))
        assertEquals(ToolCall("remove_from_list", mapOf("list" to "notlar", "item" to "kalem alıncak")), one("kalem alıncak notu sil"))
        assertEquals(ToolCall("remember_fact", mapOf("fact" to "kızımın doğum günü 12 mart")), one("bunu hatırla: kızımın doğum günü 12 mart"))
        assertEquals(ToolCall("remember_fact", mapOf("fact" to "arabamın plakası 16 abc 123")), one("arabamın plakası 16 abc 123 olduğunu hatırla"))
        assertEquals(ToolCall("list_memory"), one("neleri hatırlıyorsun"))
        assertEquals(ToolCall("remember_fact", mapOf("fact" to "yarın markete gidilecek")), one("yarın markete gidilecek bunu hatırla"))
        assertEquals(ToolCall("forget_fact", mapOf("topic" to "plaka")), one("plaka bilgisini unut"))
        // hatırlat (hatırlatma) ile karışmasın
        assertEquals("set_reminder", one("10 dakika sonra bana çamaşırı hatırlat").name)
    }

    // ======================= REVIEW_2026-12-04 uygulaması =======================

    /** Sabit "bugün": Cuma 2026-12-04 14:00 */
    private val pf = LocalCommandParser {
        Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 4, 14, 0, 0); set(Calendar.MILLISECOND, 0) }
    }
    private fun onePf(text: String): ToolCall {
        val r = pf.parse(text)
        assertTrue("tam eşleşmedi: '$text' -> $r", r.fullyMatched)
        return r.calls.single()
    }

    // P0-3
    @Test fun p0_3_onayCumlesindekiDuzeltmeOnaySayilmaz() {
        for (t in listOf("evet ama geldim yaz", "evet ama annem değil babam", "evet değiştir", "evet ama şunu yaz", "bilmem", "feneri aç"))
            assertNull(t, Assistant.classifyYesNo(t))
        for (t in listOf("evet", "tamam gönder", "evet lütfen", "Evet gönder", "tamam", "olur"))
            assertEquals(t, true, Assistant.classifyYesNo(t))
        for (t in listOf("hayır gönderme", "yok yok gönder", "vazgeç", "iptal"))
            assertEquals(t, false, Assistant.classifyYesNo(t))
    }

    // P0-1
    @Test fun p0_1_alarmSaatiEslesmesi() {
        val m = AlarmTimeMatcher
        assertFalse(m.matches("07:30", 19, 30, true))
        assertTrue(m.matches("19:30", 19, 30, true))
        assertTrue(m.matches("7:30 ÖS", 19, 30, false))
        assertFalse(m.matches("7:30 ÖÖ", 19, 30, false))
        assertFalse(m.matches("7:30", 19, 30, false))
        assertTrue(m.matches("12:00 ÖÖ", 0, 0, false))
        assertTrue(m.matches("12:30 ÖS", 12, 30, false))
        assertTrue(m.matches("ÖÖ 7:00 Pzt Sal Çar", 7, 0, false))
        assertFalse(m.matches("7:00 ÖS", 7, 0, false))
        assertTrue(m.matches("Alarm, 06:45, Pzt Sal", 6, 45, true))
        assertFalse(m.matches("07:05", 7, 0, true))
        assertFalse(m.matches("17:00", 7, 0, true))
        assertFalse(m.matches("07:001", 7, 0, true))
        assertTrue(m.matches("7:30 PM", 19, 30, false))
        assertTrue(m.hasMinute("Alarm 07:30", 30))
        assertFalse(m.hasMinute("Alarm 07:30", 0))
    }

    // P0-2
    @Test fun p0_2_zamanliKomutSimdiCalismaz() {
        for (t in listOf(
            "yemekten sonra annemi ara", "10 dakika sonra feneri kapat", "yarım saat sonra sesi kapat",
            "ahmet ve mehmeti ara", "eve gelince annemi ara", "yarın annemi ara", "işten çıkmadan önce sesi kapat",
        )) assertTrue("çağrı üretmemeli: $t -> ${p.parse(t)}", p.parse(t).calls.isEmpty())
        // regresyon: sıralı çoklu komutlar
        assertEquals(listOf("toggle_flashlight", "set_volume"), p.parse("feneri aç sonra sesi kıs").calls.map { it.name })
        val r3 = p.parse("feneri kapat ve sesi kıs sonra müziği durdur")
        assertTrue(r3.fullyMatched)
        assertEquals(3, r3.calls.size)
        assertEquals(listOf("toggle_flashlight", "call_contact"), p.parse("feneri aç ve annemi ara").calls.map { it.name })
        // zaman kullanan komutlar korumadan muaf
        assertEquals("set_alarm", one("yarın 7'de alarm kur").name)
        assertEquals("get_weather", one("yarın hava nasıl olacak").name)
    }

    @Test fun p0_2_kismiCalistirmaKurali() {
        val call = ToolCall("toggle_flashlight", mapOf("on" to true))
        assertFalse(LocalCommandParser.shouldRunPartial(LocalCommandParser.Result(listOf(ToolCall("call_contact")), listOf("yemekten"))))
        assertTrue(LocalCommandParser.shouldRunPartial(LocalCommandParser.Result(listOf(call), listOf("lütfen"))))
        assertTrue(LocalCommandParser.shouldRunPartial(LocalCommandParser.Result(listOf(call), listOf("hadi şimdi"))))
        assertTrue(LocalCommandParser.shouldRunPartial(LocalCommandParser.Result(listOf(call), emptyList())))
        assertFalse(LocalCommandParser.shouldRunPartial(LocalCommandParser.Result(emptyList(), emptyList())))
        assertFalse(LocalCommandParser.shouldRunPartial(p.parse("feneri aç ve bana bir fıkra anlat")))
        assertTrue(LocalCommandParser.isDeferred("yemekten sonra annemi ara"))
        assertFalse(LocalCommandParser.isDeferred("akşam 7 alarmını kapat"))
        assertFalse(LocalCommandParser.isDeferred("bir sonraki şarkı"))
    }

    // P0-6
    @Test fun p0_6_onayPolitikasi() {
        assertFalse(ToolPolicy.needsConfirmation("remember_fact", false, Origin.LOCAL, false))
        assertTrue(ToolPolicy.needsConfirmation("remember_fact", false, Origin.GEMINI, false))
        assertTrue(ToolPolicy.needsConfirmation("create_routine", false, Origin.GEMINI, false))
        assertTrue(ToolPolicy.needsConfirmation("set_contact_alias", false, Origin.GEMINI, false))
        assertTrue(ToolPolicy.needsConfirmation("open_app", false, Origin.GEMINI, true))
        assertTrue(ToolPolicy.needsConfirmation("call_contact", false, Origin.GEMINI, true))
        assertFalse(ToolPolicy.needsConfirmation("get_weather", false, Origin.GEMINI, true))
        assertFalse(ToolPolicy.needsConfirmation("open_app", false, Origin.GEMINI, false))
        assertFalse(ToolPolicy.needsConfirmation("call_contact", false, Origin.LOCAL, true))
        // SECURITY §6: her CONFIRM aracı, her kaynakta ve her durumda onaysız çalışmaz
        val confirmTools = ToolCatalog.all.filter { it.risk == RiskLevel.CONFIRM }
        assertTrue(confirmTools.map { it.name }.containsAll(listOf("send_whatsapp_message", "reply_message", "clear_list")))
        for (spec in confirmTools) for (o in Origin.values()) for (t in listOf(true, false))
            assertTrue("${spec.name} $o $t", ToolPolicy.needsConfirmation(spec.name, spec.risk == RiskLevel.CONFIRM, o, t))
        val q = ToolPolicy.describe(ToolCall("create_routine", mapOf("trigger" to "günaydın", "steps" to "hava nasıl; annemi ara")))
        assertTrue(q, q.contains("günaydın") && q.contains("annemi ara") && q.endsWith("?"))
    }

    // P0-7
    @Test fun p0_7_mesajKisiEslesmesiVeYanitHedefi() {
        assertFalse(MessageMatch.senderMatches("Kalinli Alper", "ali"))
        assertFalse(MessageMatch.senderMatches("Natali", "ali"))
        assertTrue(MessageMatch.senderMatches("Ali Veli", "ali"))
        assertTrue(MessageMatch.senderMatches("Ali Veli", "Ali'ye"))
        assertTrue(MessageMatch.senderMatches("Mehmet Yılmaz", "mehmet yıl"))
        val group = Triple("Aile Grubu (Ali)", "Aile Grubu" as String?, true)
        val ali = Triple("Ali Veli", null as String?, false)
        fun pick(items: List<Triple<String, String?, Boolean>>, q: String?) =
            MessageMatch.chooseReplyTarget(items, q, { it.first }, { it.second }, { it.third })
        assertEquals(MessageMatch.Pick.Single(ali), pick(listOf(group, ali), "ali"))
        assertEquals(MessageMatch.Pick.None, pick(listOf(group), "ali"))
        assertEquals(MessageMatch.Pick.Single(group), pick(listOf(group), "aile grubu"))
        assertTrue(pick(listOf(ali, Triple("Ali Can", null, false)), "ali") is MessageMatch.Pick.Ambiguous)
    }

    // P1-1, P1-2
    @Test fun p1_1_2_fenerbahceVeBugunNe() {
        // Artık web aramasına gider (fener açılmaz)
        assertTrue(p.parse("fenerbahçe maçı kaç kaç bitti").calls.none { it.name == "toggle_flashlight" })
        assertTrue(p.parse("fenerbahçe kazandı mı").calls.isEmpty())
        assertEquals(true, one("el fenerini yak").args["on"])
        assertEquals(false, one("feneri söndür").args["on"])
        assertTrue(p.parse("bugün ne yapalım").calls.isEmpty())
        assertTrue(p.parse("bugün ne giysem").calls.isEmpty())
        assertEquals("get_time", one("bugün günlerden ne").name)
    }

    // P1-3
    @Test fun p1_3_saatAyristirma() {
        assertEquals(mapOf("hour" to 7, "minute" to 30), one("saat 7 30'da alarm kur").args)
        assertEquals(mapOf("hour" to 7, "minute" to 30), one("yedi otuzda alarm kur").args)
        assertEquals(mapOf("hour" to 6, "minute" to 45), one("sabah 6 45te uyandır").args)
        assertEquals(mapOf("hour" to 7, "minute" to 15), one("7'yi çeyrek geçe alarm kur").args)
        assertEquals(mapOf("hour" to 6, "minute" to 45), one("7'ye çeyrek var alarm kur").args)
        assertEquals(mapOf("hour" to 7, "minute" to 50), one("8'e 10 var alarm kur").args)
        assertEquals(mapOf("hour" to 0, "minute" to 0), one("gece 12'de alarm kur").args)
        assertEquals(mapOf("hour" to 11, "minute" to 0), one("öğlen 11'de alarm kur").args)
        assertEquals(mapOf("hour" to 13, "minute" to 0), one("öğlen 1'de alarm kur").args)
        assertTrue(p.parse("alarmı 7'den 8'e al").calls.isEmpty())
        assertEquals(ToolCall("set_alarm", mapOf("in_minutes" to 60)), one("1 saat sonra alarm kur"))
        assertEquals(ToolCall("cancel_alarm", mapOf("hour" to 19, "minute" to 30)), one("akşam 7 30 alarmını kapat"))
    }

    // P1-4, P1-5
    @Test fun p1_4_5_muzik() {
        assertEquals(ToolCall("media_control", mapOf("action" to "next")), one("başka bir şarkı çal"))
        assertEquals(ToolCall("media_control", mapOf("action" to "next")), one("farklı bir şarkı çal"))
        assertEquals(ToolCall("play_music", mapOf("query" to "sessiz gemi")), one("sessiz gemi çal"))
        assertEquals("set_volume", one("müziğin sesini aç").name)
        assertEquals("down", one("sesi kıs").args["action"])
    }

    // P1-7
    @Test fun p1_7_unutKomutu() {
        assertTrue(p.parse("onu unut").calls.isEmpty())
        assertTrue(p.parse("her şeyi unut").calls.isEmpty())
        assertTrue(p.parse("boşver unut").calls.isEmpty())
        val facts = listOf("Telefonumun şifresi yok", "Arabamın plakası 16 ABC 123")
        assertTrue(MemoryMatch.matchFacts(facts, "onu").isEmpty())
        assertTrue(MemoryMatch.matchFacts(facts, "ab").isEmpty())
        assertEquals(listOf("Arabamın plakası 16 ABC 123"), MemoryMatch.matchFacts(facts, "plaka"))
        assertEquals(listOf("Arabamın plakası 16 ABC 123"), MemoryMatch.matchFacts(facts, "araba plaka"))
    }

    // P1-8
    @Test fun p1_8_havaGunuSehirVeDerece() {
        assertEquals(1, onePf("cumartesi hava nasıl").args["day_offset"])
        assertEquals(3, onePf("pazartesi hava nasıl olacak").args["day_offset"])
        assertEquals(0, onePf("cuma hava nasıl").args["day_offset"])
        assertEquals(1, onePf("hafta sonu hava nasıl olacak").args["day_offset"])
        assertEquals("ankara", onePf("hava nasıl ankara'da").args["city"])
        assertTrue(p.parse("fırın kaç derece olmalı").calls.isEmpty())
        assertEquals("get_weather", one("bugün hava kaç derece").name)
        assertTrue(p.parse("haftaya hava nasıl olacak").calls.isEmpty())
    }

    // P1-9
    @Test fun p1_9_saatliHatirlatma() {
        assertEquals(ToolCall("set_reminder", mapOf("text" to "çamaşırı", "in_minutes" to 10)), one("bana 10 dakika sonra çamaşırı hatırlat"))
        assertEquals(ToolCall("set_reminder", mapOf("text" to "toplantıyı", "at" to "2026-12-05T09:00")), onePf("yarın sabah 9'da toplantıyı hatırlat"))
        assertEquals(mapOf("text" to "ilacımı içmek", "at" to "2026-12-04T20:00"), onePf("akşam 8'de bana ilacımı içmeyi hatırlat").args)
        assertEquals("2026-12-04T17:00", onePf("5'te çamaşırı hatırlat").args["at"])
        assertEquals("2026-12-05T07:00", onePf("sabah 7'de koşuyu hatırlat").args["at"])
        assertEquals("2026-12-04T16:30", onePf("saat 16:30'da annemi aramayı hatırlat").args["at"])
    }

    // P1-10
    @Test fun p1_10_listeler() {
        val r = p.parse("alışveriş listesine süt ekle ve feneri aç")
        assertTrue(r.fullyMatched)
        assertEquals(listOf("add_to_list", "toggle_flashlight"), r.calls.map { it.name })
        assertEquals(ToolCall("add_to_list", mapOf("list" to "alışveriş", "items" to "süt")), one("listeme süt ekle"))
        assertEquals(ToolCall("add_to_list", mapOf("list" to "alışveriş", "items" to "süt")), one("alışverişe süt ekle"))
        assertEquals(ToolCall("add_to_list", mapOf("list" to "alışveriş", "items" to "süt")), one("süt ekle alışveriş listesine"))
    }

    // P1-11
    @Test fun p1_11_selamlasmaVeRutinToleransi() {
        assertNotNull(SmallTalk.reply("iyi grceler"))
        assertNotNull(SmallTalk.reply("İyi geceler"))
        assertNotNull(SmallTalk.reply("iyi gecele3"))
        assertNotNull(SmallTalk.reply("teşekkür ederim"))
        assertNull(SmallTalk.reply("feneri aç"))
        assertNull(SmallTalk.reply("selim"))
        assertEquals("günaydın", MemoryMatch.closestTrigger(setOf("günaydın", "iyi geceler"), "günaydin"))
        assertNull(MemoryMatch.closestTrigger(setOf("günaydın"), "feneri aç"))
        assertNull(MemoryMatch.closestTrigger(setOf("eve", "eva"), "evi"))
    }

    // P1-25
    @Test fun p1_25_takmaAdVeYerEkleri() {
        val aliases = mapOf("baba" to "Ahmet Yılmaz", "annem" to "Ayşe Yılmaz")
        assertNull(MemoryMatch.resolveKey(aliases, "babaanne"))
        assertEquals("Ahmet Yılmaz", MemoryMatch.resolveKey(aliases, "babamı"))
        assertEquals("Ayşe Yılmaz", MemoryMatch.resolveKey(aliases, "annemi"))
        assertEquals("Ayşe Yılmaz", MemoryMatch.resolveKey(aliases, "annemle"))
        assertEquals("Ayşe Yılmaz", MemoryMatch.resolveKey(aliases, "annem"))
        val places = mapOf("iş" to "Nilüfer")
        assertNull(MemoryMatch.resolveKey(places, "işkur"))
        assertEquals("Nilüfer", MemoryMatch.resolveKey(places, "işe"))
    }

    // P1-6, P1-12, P1-13, P1-16, P1-22, P2-1, P2-12
    @Test fun p1_digerSafMantik() {
        assertTrue(Assistant.shouldFallbackToGemini(listOf(ToolResult(false, "yok", ToolResult.Code.NOT_FOUND))))
        assertFalse(Assistant.shouldFallbackToGemini(listOf(ToolResult(false, "yok", ToolResult.Code.NOT_FOUND), ToolResult(true, "tamam"))))
        assertFalse(Assistant.shouldFallbackToGemini(emptyList()))
        assertFalse(Assistant.redactForHistory("WhatsApp, Ali: şifre 1234", true).contains("1234"))
        assertEquals("merhaba", Assistant.redactForHistory("merhaba", false))

        assertEquals(39_000L, GeminiClient.parseRetryDelayMs("Please retry in 39.47s."))
        assertEquals((11 * 3600 + 6 * 60) * 1000L, GeminiClient.parseRetryDelayMs("quota exceeded, retry in 11h6m"))
        assertEquals(20_000L, GeminiClient.parseRetryDelayMs("\"retryDelay\": \"20s\""))
        assertNull(GeminiClient.parseRetryDelayMs("bir şey"))
        val msg = GeminiClient.userMessage(GeminiClient.RetriableException(503, "This model is currently experiencing high demand"))
        assertFalse(msg, msg.contains("model is"))
        assertTrue(msg, msg.contains("yoğun"))

        var n = 0
        val once = OnceCallback { n++ }
        assertTrue(once.fire()); assertFalse(once.fire()); assertEquals(1, n)

        val masked = LogMask.args(ToolCall("send_whatsapp_message", mapOf("contact_name" to "Ali", "message" to "eve geliyorum")))
        assertFalse(masked, masked.contains("eve geliyorum") || masked.contains("Ali"))
        assertFalse(LogMask.result("read_messages", "WhatsApp, Ali: selam").contains("selam"))

        assertEquals(ToolCall("show_alarms"), one("alarmlarımı göster"))
        assertEquals(ToolCall("cancel_alarm", mapOf("all" to true)), one("bütün alarmları kapat"))
    }

    // ---- Kararlar (4 Aralık) ----

    @Test fun karar4UnutHerZamanOnayli() {
        assertTrue(ToolPolicy.needsConfirmation("forget_fact", false, Origin.LOCAL, false))
        assertTrue(ToolPolicy.needsConfirmation("delete_routine", false, Origin.LOCAL, false))
        assertFalse(ToolPolicy.needsConfirmation("remember_fact", false, Origin.LOCAL, false))
    }

    @Test fun karar2SadeceIlgiliBaglam() {
        val facts = listOf("kızımın doğum günü 12 mart", "arabamın plakası 16 abc 123")
        val c = com.furkan.asistan.memory.MemoryMatch.relevantContext(
            "kızımın doğum günü ne zaman", facts, mapOf("annem" to "Ayşe Yılmaz"), mapOf("ev" to "Nilüfer"))
        assertTrue(c.contains("doğum günü"))
        assertFalse(c.contains("plaka"))
        assertFalse(c.contains("Ayşe"))
        val c2 = com.furkan.asistan.memory.MemoryMatch.relevantContext("anneme ne alsam", facts, mapOf("annem" to "Ayşe Yılmaz"), emptyMap())
        assertTrue(c2.contains("Ayşe"))
        assertEquals("", com.furkan.asistan.memory.MemoryMatch.relevantContext("fıkra anlat", facts, emptyMap(), emptyMap()))
    }

    @Test fun karar3KayitSaklamaSuresi() {
        val f = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
        val now = f.parse("2026-12-04 21:00:00")!!.time
        val lines = listOf(
            "2026-11-01 10:00:00\tS\t\teski",
            "2026-11-30 10:00:00\tS\t\thafta içi",
            "2026-12-04 20:00:00\tA\tyerel\tbugün",
            "bozuk satır",
        )
        assertEquals(2, com.furkan.asistan.conversation.HistoryLog.keepLines(lines, now, 7).size)
        assertEquals(3, com.furkan.asistan.conversation.HistoryLog.keepLines(lines, now, 40).size)
    }

    @Test fun webAramasiVeSesParcalari() {
        assertEquals("web_search", one("fenerbahçe maçı kaç kaç bitti").name)
        assertEquals("web_search", one("dolar kaç lira").name)
        assertFalse(p.parse("feneri aç").calls.any { it.name == "web_search" })
        val parts = com.furkan.asistan.voice.GeminiVoice.splitForSpeech(
            "Merhaba. Bugün hava güzel ve güneşli olacak, dışarı çıkabilirsin. Akşam biraz serinleyecek. Yanına ince bir ceket al.")
        assertTrue(parts.size >= 2)
        assertEquals("Merhaba. Bugün hava güzel ve güneşli olacak, dışarı çıkabilirsin.", parts[0])
        assertEquals(listOf("Tamam."), com.furkan.asistan.voice.GeminiVoice.splitForSpeech("Tamam."))
        assertTrue(com.furkan.asistan.voice.GeminiVoice.splitForSpeech("  ").isEmpty())
    }

    @Test fun tusVeKisayolEylemleri() {
        val L = com.furkan.asistan.launch.LaunchActions
        assertEquals(com.furkan.asistan.launch.LaunchActions.Kind.LISTEN, L.classify("android.intent.action.ASSIST", false))
        assertEquals(com.furkan.asistan.launch.LaunchActions.Kind.LISTEN, L.classify("android.intent.action.VOICE_COMMAND", true))
        assertEquals(com.furkan.asistan.launch.LaunchActions.Kind.LISTEN, L.classify(L.LISTEN, true))
        assertEquals(com.furkan.asistan.launch.LaunchActions.Kind.TOGGLE_WAKE, L.classify(L.TOGGLE_WAKE, true))
        assertEquals(com.furkan.asistan.launch.LaunchActions.Kind.ENABLE_WAKE, L.classify(L.ENABLE_WAKE, false))
        assertEquals(com.furkan.asistan.launch.LaunchActions.Kind.NORMAL_OPEN, L.classify("android.intent.action.MAIN", true))
        assertEquals(com.furkan.asistan.launch.LaunchActions.Kind.NONE, L.classify("android.intent.action.MAIN", false))
        assertEquals(com.furkan.asistan.launch.LaunchActions.Kind.NONE, L.classify("com.baska.uygulama.HACK", true))
        assertEquals(com.furkan.asistan.launch.LaunchActions.Kind.NONE, L.classify(null, true))
    }

    @Test fun adVeYardimKomutu() {
        assertEquals("Merhaba, nasıl yardımcı olabilirim?", SmallTalk.withName("Merhaba {ad}, nasıl yardımcı olabilirim?", ""))
        assertEquals("İyi geceler Ali, tatlı rüyalar.", SmallTalk.withName("İyi geceler {ad}, tatlı rüyalar.", "Ali"))
        assertEquals("İyi akşamlar Zeynep.", SmallTalk.reply("iyi akşamlar", "Zeynep"))
        assertTrue(Capabilities.isHelpRequest("Neler yapabilirsin?"))
        assertTrue(Capabilities.isHelpRequest("ne yapabilirim"))
        assertTrue(Capabilities.isHelpRequest("asistan yeteneklerin neler"))
        assertTrue(Capabilities.isHelpRequest("ne yapabilirsn"))
        assertFalse(Capabilities.isHelpRequest("alarm kur"))
        assertFalse(Capabilities.isHelpRequest("yarın"))
    }

    @Test fun olayRutinleriVeBildirimOzeti() {
        assertEquals(com.furkan.asistan.context.TriggerMatch.Event.HEADSET, com.furkan.asistan.context.TriggerMatch.eventFor("kulaklık takılınca"))
        assertEquals(com.furkan.asistan.context.TriggerMatch.Event.CHARGER, com.furkan.asistan.context.TriggerMatch.eventFor("şarja takınca"))
        assertEquals(com.furkan.asistan.context.TriggerMatch.Event.CAR, com.furkan.asistan.context.TriggerMatch.eventFor("arabaya binince"))
        assertNull(com.furkan.asistan.context.TriggerMatch.eventFor("iyi geceler"))
        assertNull(com.furkan.asistan.context.TriggerMatch.eventFor("şarj kaç"))
        assertEquals("şarja takılınca", com.furkan.asistan.context.TriggerMatch.routineKeyFor(
            com.furkan.asistan.context.TriggerMatch.Event.CHARGER, listOf("günaydın", "şarja takılınca")))

        val S = com.furkan.asistan.integration.NotificationSummary
        assertEquals("Bekleyen bildirimin yok.", S.build(emptyList()))
        val txt = S.build(listOf(
            com.furkan.asistan.integration.NotificationSummary.Item("WhatsApp", "Annem", true), com.furkan.asistan.integration.NotificationSummary.Item("WhatsApp", "Ahmet", true), com.furkan.asistan.integration.NotificationSummary.Item("Trendyol", "Kargon yola çıktı", false)))
        assertTrue(txt, txt.startsWith("3 bildirimin var."))
        assertTrue(txt, txt.contains("WhatsApp'ta 2 mesaj (Annem, Ahmet)"))
        assertTrue(txt, txt.contains("Trendyol: Kargon yola çıktı"))

        val p = LocalCommandParser()
        assertEquals(listOf("summarize_notifications"), p.parse("bildirimlerimi özetle").calls.map { it.name })
        assertEquals(listOf("summarize_notifications"), p.parse("ne bildirim var").calls.map { it.name })
        assertNotEquals(listOf("summarize_notifications"), p.parse("bildirim ayarlarını aç").calls.map { it.name })
    }

    @Test fun kisaCevap() {
        val fresh = LocalCommandParser(freshSenders = { listOf("Ayşem 🧡") })
        fun one(p: LocalCommandParser, t: String) = p.parse(t).calls.singleOrNull()
        // Taze mesaj varken kişisiz "… yaz" son mesaja yanıt
        assertEquals(ToolCall("reply_message", mapOf("message" to "tamam aşkım")), one(fresh, "tamam aşkım yaz"))
        assertEquals(ToolCall("reply_message", mapOf("message" to "eve geliyorum")), one(fresh, "eve geliyorum yaz"))
        // İlk kelime az önce yazan kişiyse alıcı odur
        assertEquals(ToolCall("reply_message", mapOf("to" to "Ayşem 🧡", "message" to "tamam aşkım")), one(fresh, "ayşeme tamam aşkım yaz"))
        // Taze mesaj yokken "… yaz" yanıt sayılmaz (Claude'a gider)
        assertNotEquals("reply_message", p.parse("tamam aşkım yaz").calls.firstOrNull()?.name)
        // Liste/şiir gibi işler yanıt sayılmaz
        assertNotEquals("reply_message", one(fresh, "bana bir şiir yaz")?.name)
        assertEquals("add_to_list", one(fresh, "alışveriş listesine süt yaz")?.name)
        // Açık "cevap ver" her zaman yanıt
        assertEquals(ToolCall("reply_message", mapOf("message" to "geliyorum")), one(p, "cevap ver geliyorum"))
        assertEquals(ToolCall("reply_message", mapOf("message" to "tamam")), one(p, "tamam diye cevap ver"))
        assertEquals(ToolCall("reply_message", mapOf("to" to "ahmet", "message" to "geliyorum")), one(p, "ahmete cevap ver geliyorum"))
    }

    @Test fun sozluOnayBicimleri() {
        for (t in listOf("evet kayıt et", "evet kaydet", "tamamdır", "olur gönder", "evet ekle", "hıhı"))
            assertEquals(t, true, Assistant.classifyYesNo(t))
        assertEquals(false, Assistant.classifyYesNo("hayır kaydetme"))
        assertNull(Assistant.classifyYesNo("evet ama iş yeri olarak kaydet"))
    }

    @Test fun yanlisDuyulanSesKomutlari() {
        fun vol(t: String) = p.parse(t).calls.singleOrNull()
        val v75 = ToolCall("set_volume", mapOf("action" to "set", "level" to 75))
        for (t in listOf("okul 75 yap", "kaç seviyesine 75 kat", "kesin 75 mi", "75 yap", "sesi 75 yap", "ses seviyesini 75 yap", "sesi 75'e çek"))
            assertEquals(t, v75, vol(t))
        // 100'den büyük ya da başka bir şeyin sayısı ses sayılmaz
        assertNotEquals("set_volume", vol("134 yap")?.name)
        assertNotEquals("set_volume", vol("parlaklığı 75 yap")?.name)
        assertNotEquals("set_volume", vol("alarmı 7 yap")?.name)
    }

    @Test fun sarkisiAc() {
        assertEquals(ToolCall("play_music", mapOf("query" to "tarkan")), p.parse("tarkan şarkısı aç").calls.singleOrNull())
        assertEquals(ToolCall("play_music", mapOf("query" to "sezen aksu")), p.parse("sezen aksu şarkılarını aç").calls.singleOrNull())
        assertNotEquals("play_music", p.parse("kamerayı aç").calls.firstOrNull()?.name)
        assertNotEquals("play_music", p.parse("wifi aç").calls.firstOrNull()?.name)
    }
}
