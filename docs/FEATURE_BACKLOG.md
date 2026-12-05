# FEATURE BACKLOG — Sesli Asistan

Durum: v1 (Phase 1, 1 Aralık 2026). Bir fikir kapsama ancak kullanıcı onayıyla girer.
Kapsam sırası: MASTER_PROMPT'taki özellikler + aşağıdaki öneriler.

Değerlendirme: Uygulanabilirlik (Kolay / Orta / Zor), Android kısıtı, iş yükü (S = birkaç saat, M = 1–2 gün, L = 3+ gün).

---

## NOW — MVP (Phase 2)

| Özellik | Kullanıcı faydası | Uygulanabilirlik | Android kısıtı | İş yükü |
|---|---|---|---|---|
| Mikrofon butonu + art arda konuşma | Temel kullanım | Kolay | Yok | M |
| Türkçe STT (Google) + Vosk yedek | Offline komut | Orta | Yok | M |
| Yerel komut ayrıştırıcı (ara, ses, fener, alarm, zamanlayıcı, uygulama aç, pil) | İnternetsiz hızlı komut | Orta | Yok | L |
| Gemini function calling | Serbest cümle ve çok adımlı komut | Orta | Yok | M |
| TTS yanıt (Samsung / Google seçilebilir) | Sesli cevap | Kolay | Yok | S |
| Wake word prototipi (VAD + Vosk) | Eller serbest | Zor | Var (arka plan mikrofon kuralları) | L |
| İzinler ekranı + kurulum rehberi | Sideload kurulumunu kolaylaştırır | Kolay | Var (kısıtlı ayarlar) | S |

## NEXT — Entegrasyonlar ve akıllı özellikler (Phase 3–4)

| Özellik | Kullanıcı faydası | Uygulanabilirlik | Android kısıtı | İş yükü | Öncelik |
|---|---|---|---|---|---|
| WhatsApp mesaj gönderme (onaylı) | En sık kullanılan iletişim | Orta | Var (Accessibility gerekir) | M | Yüksek |
| Bildirim okuma + bildirimden yanıt | "Annemin son mesajını oku", telefona dokunmadan cevap | Orta | Var (bildirim erişimi) | M | Yüksek |
| **Kişi takma adları** ("annem", "eşim", "çocuğun okulu" → rehber kaydı) | Doğal konuşma; master prompt örneklerinin çoğu buna dayanıyor | Kolay | Yok | S | Yüksek |
| Spotify / YouTube başlatma + medya kontrol | Araçta ve evde müzik | Orta | Yok | M | Yüksek |
| Navigasyon başlatma ("eve git", "işe git") | Araç kullanırken | Kolay | Yok | S | Yüksek |
| **Araç modu**: telefon arabanın Bluetooth'una bağlanınca wake word otomatik açılır, bağlantı kopunca kapanır | Wake word'ün en çok işe yaradığı yer araç; pili sadece orada harcar | Orta | Var (arka plandan mikrofon servisi başlatma kısıtı; asistan rolüyle denenecek) | M | Yüksek |
| **Sabah brifingi** ("günaydın" → hava, takvim, okunmamış önemli mesajlar) | Master prompt'taki "sabah işe giderken" senaryosu tek komutla | Kolay | Yok | S | Orta |
| Hatırlatıcı ve not / market listesi | Günlük işler | Kolay | Yok | S | Orta |
| **Gelen arama duyurusu** ("Annen arıyor, açayım mı?") | Eller doluyken arama yanıtlama | Orta | Var (`ANSWER_PHONE_CALLS` izni, arama ekranı üstünde çalışma) | M | Orta |
| Rutinler (kullanıcının tanımladığı çok adımlı komutlar: "eve gidiyorum" = 3 adım) | Tekrar eden çok adımlı komutları tek kelimeye indirir | Orta | Yok | M | Orta |

## LATER — Araştırma / deneme

| Özellik | Neden sonra | Android kısıtı |
|---|---|---|
| Konuma bağlı hatırlatma ("markete gelince süt hatırlat") | Geofence + arka plan konum izni, pil maliyeti | Var |
| WhatsApp sesli mesaj gönderme | Accessibility ile kayıt tuşuna basılı tutmak kırılgan | Var |
| Gemini Live ile "sohbet modu" | Doğal ama sürekli internet ve maliyet | Yok |
| Telefonda yerel LLM | Türkçe araç çağırmada güvenilirlik düşük, RAM ve depolama sorunu | Yok |
| Whisper tabanlı daha doğru offline STT | ~250 MB+, depolama şu an yetersiz | Yok |
| Özel wake word modeli (openWakeWord) | Vosk doğruluğu yetersiz kalırsa | Yok |
| Hassas işlemlerde ekran onayı zorunlu ayarı | Başkasının sesiyle komut riskine karşı | Yok |

---

## Kapsam dışı

- Ödeme, para transferi, alışveriş (SECURITY §2: `BLOCKED`)
- İkinci WhatsApp (Dual Messenger / user 150)
- Root gerektiren sistem ayarları (Wi-Fi / Bluetooth doğrudan aç-kapa — ayar paneli açılır)
