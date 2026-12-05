# ARCHITECTURE — Sesli Asistan (Android)

Durum: **v2 (Phase 1, 1 Aralık 2026)** — Phase 0 cihaz bilgileriyle güncellendi.
Hedef cihaz: Samsung Galaxy S24 FE (SM-S721B, arm64, 8 GB RAM), **One UI 8.5 / Android 16 / API 36**.
Güvenlik kuralları ve tehdit modeli: `docs/SECURITY.md`. Özellik önceliklendirmesi: `docs/FEATURE_BACKLOG.md`.

---

## 1. Genel akış

```
 Tetikleyici                Ses katmanı                 Anlama                    Yürütme                 Yanıt
┌──────────────┐     ┌──────────────────────┐    ┌───────────────────┐    ┌────────────────────┐   ┌──────────┐
│ Mikrofon btn │     │ AudioCapture (16kHz) │    │ LocalParser (TR)  │    │ ToolRegistry       │   │ TTS      │
│ Asistan rolü │──▶ │ VAD                  │──▶│   └─ anlamadıysa ─▶│──▶│ Validator + Risk   │──▶│ + UI     │
│ Wake word    │     │ STT (sistem / Vosk)  │    │ GeminiOrchestrator│    │ ConfirmationGate   │   │ kartları │
│ Bildirim     │     └──────────────────────┘    │ (function calling)│    │ Executor'lar       │   └──────────┘
└──────────────┘                                  └───────────────────┘    └────────────────────┘
                                ▲                                                    │
                                └──────────── ConversationManager (oturum, bağlam, sessizlik zamanlayıcısı) ◀──┘
```

Temel kural: **Gemini telefona dokunmaz.** Gemini sadece `functionCall` döndürür. Uygulama bu çağrıyı şemaya göre doğrular, risk seviyesine göre onay alır ve kendi executor'ı ile çalıştırır. Sonuç Gemini'ye `functionResponse` olarak geri döner.

---

## 2. Bileşenler ve sorumluluklar

| # | Bileşen | Sorumluluk | Bağımlı olduğu |
|---|---|---|---|
| 1 | **AssistantService** (Foreground Service, `microphone` tipi) | Mikrofon oturumunun sahibi. Kalıcı bildirim, wake word döngüsü, oturum yaşam döngüsü. | AudioCapture, WakeWordEngine |
| 2 | **AssistantInteractionService** (`VoiceInteractionService`) + **SessionService** | Varsayılan dijital asistan rolü. Sistem kısayoluyla açılan asistan arayüzü. Arka plandan mikrofon servisi başlatma muafiyetinin kaynağı. | AssistantService |
| 3 | **AudioCapture** | Tek bir `AudioRecord` örneği (16 kHz mono PCM). Ses akışını VAD, wake word ve STT'ye dağıtır. Aynı anda iki bileşenin mikrofonu açmasını engeller. | — |
| 4 | **VadEngine** | Konuşma var/yok tespiti. Wake word motoru yalnızca konuşma varken çalışır (pil). Oturum sonu sessizlik tespiti. | AudioCapture |
| 5 | **WakeWordEngine** | Uyandırma kelimesi tespiti (bkz. TECHNOLOGY_DECISIONS §1). Arayüz soyut: motor değiştirilebilir. | VadEngine |
| 6 | **SpeechToText** | `SttProvider` arayüzü. Uygulamaları: `SystemSttProvider` (Android `SpeechRecognizer`), `VoskSttProvider` (offline yedek). | AudioCapture |
| 7 | **LocalCommandParser** | Türkçe kural tabanlı ayrıştırıcı. Sık komutları offline ve <50 ms'de `ToolCall` listesine çevirir. Bağlaçları ("ve", "sonra", virgül) böler. | ToolRegistry şemaları |
| 8 | **GeminiOrchestrator** | Yerel ayrıştırıcının çözemediği veya çok adımlı istekleri Gemini'ye gönderir. Araç döngüsünü yönetir (çağrı → sonuç → sonraki çağrı). Maksimum adım ve zaman aşımı sınırı. | GeminiClient, ToolRegistry, MemoryManager |
| 9 | **GeminiClient** | İnce REST istemcisi (`generateContent`, function calling). Model kimliği ayarlardan gelir. Retry, timeout, hata eşlemesi. | OkHttp, kotlinx.serialization |
| 10 | **ToolRegistry** | Tüm araçların tek kaynağı: ad, açıklama, JSON şema, risk seviyesi, gerekli izinler, executor. Hem yerel ayrıştırıcı hem Gemini aynı şemayı kullanır. | — |
| 11 | **ToolValidator + ConfirmationGate** | Parametre doğrulama (tip, aralık, kişi eşleşmesi). Riskli araçlarda sesli onay ("Göndereyim mi?"). Belirsizlikte soru sorar. | ConversationManager |
| 12 | **Executors** | Gerçek işlemi yapan sınıflar: `PhoneExecutor`, `MediaExecutor`, `SystemExecutor`, `MessagingExecutor`, `AlarmExecutor`, `NavigationExecutor`, `AccessibilityExecutor`… Her biri `ToolResult(success, message, data)` döndürür. | Android API'leri |
| 13 | **NotificationReader** (`NotificationListenerService`) | Gelen bildirimleri hafızada (RAM) kısa süre tutar; "annemin son mesajı" gibi sorguları yanıtlar; RemoteInput ile yanıt. Aktif medya oturumlarına erişim de bu izinle sağlanır. | — |
| 14 | **AssistantAccessibilityService** | Sadece Intent ile yapılamayan işlemler: WhatsApp'ta "Gönder"e basmak, YouTube'da ilk sonuca dokunmak. Paket bazında beyaz liste. Ödeme/şifre alanlarında devre dışı. | — |
| 15 | **ConversationManager** | Oturum durumu (IDLE → LISTENING → THINKING → SPEAKING → LISTENING…), sessizlik zamanlayıcısı, barge-in, son N mesaj bağlamı, bekleyen onaylar. | Tüm katmanlar |
| 16 | **MemoryManager** | Room tabanlı kalıcı hafıza: tercihler, kişi ilişkileri ("eşim" → kişi), rutinler, notlar, listeler. Görüntüle/ekle/sil/kapat. Gemini'ye sadece ilgili kayıtlar gider. | Room |
| 17 | **TextToSpeech** | Android `TextToSpeech` (Türkçe). Kısa yanıt şablonları. Ses odağı (audio focus) yönetimi. | — |
| 18 | **PermissionManager** | İzin durumlarını tek ekranda toplar, eksik izinde ilgili ayar sayfasına yönlendirir (Accessibility, Notification access, pil optimizasyonu, Samsung "uyumayan uygulamalar", varsayılan asistan). | — |
| 19 | **UI (Compose)** | Ana ekran (mikrofon, konuşma kartları), Ayarlar, Hafıza, İzinler, Tanılama (son araç çağrıları ve hatalar). | ViewModel'ler |

---

## 3. Paket yapısı

Başlangıçta **tek `app` modülü**, paketlerle ayrılmış katmanlar. Gerekçe: tek geliştirici, hızlı build, basit Gradle. Bir paket büyüdüğünde (ör. `voice`) ayrı Gradle modülüne taşınır.

```
com.furkan.asistan
├── app/            Application, DI (manuel veya Hilt — bkz. TECHNOLOGY_DECISIONS)
├── service/        AssistantService, AssistantInteractionService, BootReceiver
├── voice/
│   ├── audio/      AudioCapture
│   ├── vad/
│   ├── wakeword/
│   ├── stt/        SttProvider, SystemSttProvider, VoskSttProvider
│   └── tts/
├── nlu/
│   ├── local/      LocalCommandParser, TurkishNormalizer, sayı/zaman ayrıştırıcı
│   └── gemini/     GeminiClient, GeminiOrchestrator, dto/
├── tools/
│   ├── ToolRegistry, ToolSpec, ToolCall, ToolResult, RiskLevel
│   ├── validation/ ToolValidator, ConfirmationGate
│   └── executors/  phone/, media/, system/, messaging/, alarm/, navigation/, info/
├── integration/
│   ├── notifications/  NotificationReader
│   ├── accessibility/  AssistantAccessibilityService, app-specific scripts/
│   └── contacts/       ContactResolver (fuzzy eşleşme, takma adlar)
├── conversation/   ConversationManager, SessionState
├── memory/         Room entity/dao, MemoryManager
├── settings/       DataStore, SecureKeyStore (Keystore)
└── ui/             screens/, components/, theme/
```

---

## 4. Araç (tool) şeması

Her araç tek bir `ToolSpec` ile tanımlanır. Aynı tanımdan hem Gemini `functionDeclarations` üretilir hem yerel doğrulama yapılır.

```kotlin
data class ToolSpec(
    val name: String,                 // "call_contact"
    val description: String,          // Türkçe, Gemini için
    val parameters: JsonSchema,       // tip, zorunlu alanlar, enum, min/max
    val risk: RiskLevel,              // SAFE, CONFIRM, BLOCKED
    val requiredPermissions: List<String>,
    val needsNetwork: Boolean,
    val executor: ToolExecutor
)

enum class RiskLevel { SAFE, CONFIRM, BLOCKED }
```

MVP araç seti:

| Araç | Parametreler | Risk |
|---|---|---|
| `call_contact` | `contact_name` | SAFE (tek eşleşme) / CONFIRM (çoklu) |
| `set_volume` | `stream` (media/ring/alarm), `level` 0-100 **veya** `delta` | SAFE |
| `toggle_flashlight` | `on` | SAFE |
| `set_brightness` | `level` 0-100 | SAFE |
| `set_alarm` | `hour`, `minute`, `label?`, `days?` | SAFE |
| `start_timer` | `seconds`, `label?` | SAFE |
| `open_app` | `app_name` | SAFE |
| `get_battery` | — | SAFE |
| `open_settings_panel` | `panel` (wifi/bluetooth/internet/volume) | SAFE |

Phase 3 ile eklenecekler: `send_whatsapp_message` (CONFIRM), `read_notifications`, `reply_to_notification` (CONFIRM), `search_youtube`, `play_youtube_first`, `play_spotify`, `media_control`, `start_navigation`, `get_weather`, `get_news`, `create_reminder`, `add_to_list`, `read_calendar`, `remember_fact`, `forget_fact`.

---

## 5. Anlama akışı (hibrit)

```
metin ──▶ TurkishNormalizer (küçük harf, Türkçe karakter, sayılar: "yedide" → 7)
      ──▶ LocalCommandParser
             ├─ tüm parçalar güvenle eşleşti (skor ≥ eşik) ──▶ ToolCall listesi ──▶ yürüt
             └─ en az bir parça eşleşmedi / çok adımlı / soru
                    ├─ internet var  ──▶ GeminiOrchestrator
                    └─ internet yok  ──▶ eşleşen kısımları yürüt + "Bu kısım için internet gerekiyor."
```

Gemini döngüsü:
1. İstek: sistem talimatı (kısa yanıt, Türkçe, sadece araçlarla işlem yap) + son konuşma bağlamı + ilgili hafıza kayıtları + `functionDeclarations`.
2. Yanıtta `functionCall` varsa → doğrula → gerekirse onay → çalıştır → `functionResponse` ile geri gönder.
3. En fazla 6 araç turu, toplam 20 sn zaman aşımı. Aşılırsa tamamlanan ve tamamlanamayan adımlar dürüstçe raporlanır.
4. Son metin yanıtı TTS'e gider.

Not: Güncel Gemini modellerinde sampling parametreleri (temperature vb.) kullanımdan kaldırılmış durumda; istemci bu alanları göndermez.

---

## 6. Ses ve arka plan yaşam döngüsü

### 6.1. Durum makinesi

```
           ┌─────────── sessizlik (8 sn) ───────────┐
           ▼                                         │
 [STANDBY] ──wake word / buton / asistan rolü──▶ [LISTENING] ──konuşma bitti──▶ [THINKING]
    ▲  (VAD + wake word, düşük güç)                   ▲                              │
    │                                                 └──────── [SPEAKING] ◀──────────┘
    └────────── "tamam / görüşürüz" / zaman aşımı ─────────────────┘
```

### 6.2. Android kısıtları ve çözüm

| Kısıt | Etki | Çözüm |
|---|---|---|
| Arka planda başlatılan foreground service mikrofona erişemez (Android 11+) | Wake word servisi uygulama kapalıyken kendi kendine açılamaz | Servisi uygulama ön plandayken veya muaf durumlarda başlat: (a) uygulama `VoiceInteractionService` sağlayan varsayılan asistan, (b) bildirim aksiyonu, (c) widget. Servis bir kez başladıktan sonra çalışmaya devam eder. |
| Arka plandan foreground service başlatma yasağı (Android 12+) | Aynı | Aynı istisnalar + pil optimizasyonu muafiyeti |
| `BOOT_COMPLETED` mikrofon servisi başlatamaz (Android 14+) | Telefon yeniden başlayınca wake word otomatik dönmez | Boot'ta "Asistanı başlat" bildirimi göster (dokununca başlar). Sistem varsayılan asistanın `VoiceInteractionService`'ini boot sonrası bağladığında servisi oradan başlatmayı dene. **Hangisinin S24 FE'de çalıştığı Phase 2'de test edilecek.** |
| Donanımsal hotword (DSP) yalnızca sistem/ayrıcalıklı uygulamalara açık | "Hey Google" gibi sıfır pilli dinleme yapılamaz | Yazılım tabanlı dinleme: VAD kapısı + hafif wake word motoru |
| Samsung uyku yönetimi | Servis birkaç saat sonra öldürülebilir | Pil optimizasyonundan muafiyet isteği + "Hiç uyumayan uygulamalar" listesine ekleme rehberi; servis `START_STICKY`; izleme logu |
| Ekran kapalı | Uygulama açma, Accessibility tıklamaları ekran açık ister | Kilit yok varsayımıyla: gereken işlemlerde `setTurnScreenOn` / `setShowWhenLocked` ile bir aktivite açıp ekranı uyandır. Arama, alarm, medya, TTS, bildirim okuma ekran kapalıyken çalışır. |
| Mikrofon gizlilik göstergesi | Mikrofon açıkken yeşil nokta görünür | Normal kabul edilir; kalıcı bildirim "Asistan dinliyor" der, tek dokunuşla durdurulur. |

### 6.3. Pil stratejisi
- STANDBY'da sadece VAD çalışır (çok düşük CPU). Wake word motoru yalnızca VAD konuşma algıladığında beslenir.
- Kullanıcı ayarı: "Wake word sadece şarjdayken" / "Belirli saatlerde" / "Her zaman".
- Hedef: STANDBY modunda saatte ≤ %1–1,5 ek tüketim. Phase 2'de `dumpsys batterystats` ile ölçülecek; hedef tutmazsa varsayılan mod "sadece buton + asistan kısayolu" olur.

---

## 7. Entegrasyon stratejileri (özet)

| Alan | Birincil yöntem | Yedek / ek |
|---|---|---|
| Arama | `ACTION_CALL` + `CALL_PHONE`; kişi `ContactsContract` ile bulanık eşleşme | `ACTION_DIAL` |
| Alarm / zamanlayıcı | `AlarmClock.ACTION_SET_ALARM` / `ACTION_SET_TIMER` (`EXTRA_SKIP_UI`) | — |
| Ses / fener / parlaklık | `AudioManager`, `CameraManager.setTorchMode`, `Settings.System` (`WRITE_SETTINGS`) | — |
| Wi-Fi / Bluetooth | `Settings.Panel` ekranını açma | — |
| WhatsApp gönderme | Sohbeti hazır metinle aç (`wa.me` / `ACTION_SEND` + paket) → sesli onay → Accessibility ile "Gönder" | Kullanıcı elle gönderir |
| WhatsApp okuma / yanıt | `NotificationListenerService` + bildirimin RemoteInput aksiyonu | — |
| YouTube | Arama Intent'i (YouTube paketi) | İlk videoyu oynatma: Accessibility ile ilk sonuca dokunma veya opsiyonel YouTube Data API anahtarıyla video ID bulup doğrudan açma |
| Spotify | `MEDIA_PLAY_FROM_SEARCH` Intent'i / `spotify:` deep link | Spotify App Remote SDK (LATER, Spotify geliştirici kaydı gerekir) |
| Medya kontrol | `MediaSessionManager.getActiveSessions` (bildirim erişimi izniyle) → `TransportControls` | Medya tuşu olayları |
| Navigasyon | `google.navigation:q=` Intent | Geo URI |
| Takvim | `CalendarContract` | — |
| Hava / haber | Gemini (Google Search grounding) | Açık hava durumu API'si (LATER) |

---

## 8. Veri ve gizlilik

- Ham ses kaydedilmez; STT sonrası sadece metin tutulur.
- Konuşma geçmişi cihazda, Room'da; varsayılan saklama süresi 30 gün (ayarlanabilir).
- Gemini'ye giden veri: o anki istek metni, son birkaç mesaj, ilgili hafıza kayıtları, araç sonuçları. Bildirim içerikleri yalnızca kullanıcı bunları sorduğunda gönderilir. Ayarlar ekranında bu liste yazılı olarak gösterilir.
- API anahtarı: Android Keystore anahtarıyla şifrelenmiş DataStore. Loglarda maskelenir.

---

## 9. Hata yönetimi

- Her executor `ToolResult` döndürür: `success`, kullanıcıya söylenecek kısa `message`, opsiyonel `data`.
- İzin eksikse sonuç `PERMISSION_MISSING` olur ve asistan "Bunun için kişi erişimi izni lazım, ayarları açayım mı?" der.
- Ağ hatası: yerel çözülebilen kısım yürütülür, kalan kısım için bilgi verilir.
- Tanılama ekranı son 50 araç çağrısını, süresini ve hatasını gösterir (geliştirme ve test için).

---

## 10. Açık sorular

Phase 0'da cevaplananlar:
- ~~Varsayılan `RecognitionService`~~ → `com.google.android.tts` (Speech Services by Google). Türkçe on-device desteği uygulama içinden `SpeechRecognizer.checkRecognitionSupport()` ile sorgulanacak (Phase 2, ilk iş).
- ~~Yüklü TTS motorları~~ → Samsung TTS (öncelikli) ve Google TTS (Türkçe paketi yüklü). Kalite karşılaştırması Phase 2'de kulakla yapılacak; ayarlardan seçilebilir olacak.
- Bixby yüklü (`bixby.wakeup` dahil). "Hi Bixby" açıksa mikrofon paylaşımı ve yanlış tetikleme açısından kapatılması önerilecek.

Hâlâ açık (Phase 2'de cihazda cevaplanacak):
1. Google tanıyıcının Türkçe on-device (offline) modu var mı?
2. Varsayılan asistan rolü ile boot sonrası mikrofon servisini başlatmak mümkün mü?
3. Samsung yan tuş uzun basma kısayolunun varsayılan dijital asistana atanıp atanamadığı (One UI 8.5).
4. VAD + wake word STANDBY modunun gerçek pil tüketimi.
5. Vosk küçük Türkçe modelinin gürültülü ortamda doğruluğu.
6. Samsung Saat'in `AlarmClock.EXTRA_SKIP_UI` desteği (alarm kurarken ekran açılıyor mu?).

## 11. Cihaz kısıtları (Phase 0 bulguları)

| Bulgu | Etki | Karar |
|---|---|---|
| Boş depolama 1,2 GB (%99 dolu) | Kurulum, model dosyası ve arka plan servisi kararlılığı riskli | Phase 2 öncesi kullanıcı yer açacak. Uygulama ilk açılışta boş alanı kontrol eder; < 500 MB ise uyarır ve Vosk modelini yüklemez (sadece sistem STT). |
| arm64-v8a | — | `abiFilters += "arm64-v8a"`; diğer ABI'ler paketlenmez |
| İkinci kullanıcı profili (user 150) | Dual Messenger / Güvenli Klasör'deki uygulamalar görünmeyebilir | Entegrasyonlar sadece ana profil (user 0) için; ikinci WhatsApp desteklenmez |
| Varsayılan asistan şu an Google | — | Kurulum rehberinde rol değiştirme adımı |
