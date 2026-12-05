# TECHNOLOGY DECISIONS — Sesli Asistan

Durum: v2 — 4 Kasım 2026 araştırması + 1 Aralık 2026 Phase 0 cihaz doğrulaması. "Doğrulanacak" işaretli kararlar Phase 0–2'de S24 FE üzerinde test edilecek.

Her karar: **Seçim → Gerekçe → Elenenler → Risk**.

---

## 1. Uyandırma kelimesi (wake word)

**Seçim (prototip):** VAD kapısı + **Vosk küçük Türkçe modeli (`vosk-model-small-tr-0.3`, ~35 MB, Apache 2.0)** ile kısıtlı gramer modunda anahtar kelime tespiti.
- Vosk, tanıyıcıyı sadece birkaç kelimeyle sınırlayan gramer modunu destekler (`["hey asistan", "[unk]"]`). Böylece Türkçe ve kullanıcının seçtiği herhangi bir kelime, model eğitmeden çalışır.
- VAD konuşma algılamadıkça Vosk beslenmez; pil tüketimi bu şekilde düşük tutulur.

**Elenenler:**
| Seçenek | Neden elendi |
|---|---|
| Picovoice Porcupine | Desteklenen diller arasında Türkçe yok. Ayrıca SSS'ye göre mobilde arka planda çalışma varsayılan lisansta yok (satış ekibiyle görüşme gerekiyor). |
| Android donanımsal hotword (`AlwaysOnHotwordDetector`, DSP) | Ayrıcalıklı/sistem uygulamalarına özel; sideload uygulama kullanamaz. |
| sherpa-onnx keyword spotting | Hazır Türkçe KWS modeli bulunamadı. LATER: sherpa-onnx'in Türkçe ASR modeli çıkarsa yeniden değerlendirilecek. |
| openWakeWord | Özel kelime için model eğitimi gerekir (sentetik veri, çoğunlukla İngilizce TTS). LATER: Vosk doğruluğu yetersiz kalırsa "hey asistan" için özel model denenebilir. |

**Risk:** Vosk küçük modelinin yanlış tetikleme (false positive) ve kaçırma oranı bilinmiyor. Phase 2'de ölçülecek: 1 saat TV/konuşma ortamında yanlış tetikleme sayısı, 50 denemede yakalama oranı. Kelime seçimi önemli: 3+ heceli, nadir geçen kelimeler daha iyi sonuç verir ("Hey Asistan" > "Asistan").

---

## 2. Konuşmayı metne çevirme (STT)

**Seçim:** `SttProvider` arayüzü arkasında iki uygulama:
1. **Birincil: Android `SpeechRecognizer`** (cihazın varsayılan tanıma servisi — S24 FE'de `com.google.android.tts`, Phase 0'da doğrulandı). Türkçe doğruluğu yüksek, kısmi sonuçlar veriyor, ek APK boyutu yok. API 33+ `checkRecognitionSupport` ile Türkçe on-device desteği sorgulanır; varsa `createOnDeviceSpeechRecognizer` kullanılır (offline).
2. **Yedek / offline: Vosk Türkçe küçük model.** Wake word için zaten yüklü olduğundan ek maliyeti yok. İnternet yoksa ve sistem tanıyıcısı on-device Türkçe desteklemiyorsa devreye girer.

**LATER:** Whisper small Türkçe ince ayarlı modeller (Common Voice TR üzerinde ~%17 WER bildiriliyor) whisper.cpp / sherpa-onnx ile denenebilir; daha doğru ama ~250 MB+ ve daha yüksek gecikme. Gemini'nin ayrı transkripsiyon modelleri de bulut seçeneği olarak var.

**Risk:** `SpeechRecognizer` ile özel `AudioRecord` aynı anda mikrofonu kullanamaz. AudioCapture, sistem tanıyıcısı çalışırken kendi kaydını durdurmalı (ARCHITECTURE §2, bileşen 3). Doğrulanacak.

---

## 3. Doğal dil anlama

**Seçim:** Hibrit.
- **LocalCommandParser:** Kotlin'de kural/kalıp tabanlı Türkçe ayrıştırıcı. Ek kökleri ve yaygın varyasyonlar ("aç / açar mısın / açsana"), sayı ve zaman ifadeleri ("yedi buçukta", "yarın sabah 7'de", "beş dakika"). MVP komutlarının tamamı offline.
- **Gemini function calling:** Çok adımlı istekler, yerelde çözülemeyen cümleler, bilgi soruları.

**Gemini model:** Varsayılan `gemini-3.8-flash` (Kasım 2026 itibarıyla Gemini dokümantasyonunun ana Flash modeli). Daha ucuz alternatif `gemini-3.5-flash-lite`. Model kimliği **ayarlardan değiştirilebilir**; Google sık model değiştirdiği için koda gömülmez. Phase 0'da tekrar doğrulanacak.

**Yerel LLM (offline yapay zekâ):** Teknik olarak mümkün (8 GB RAM ile 1–3B parametreli 4-bit modeller çalışır), ama Türkçe çok adımlı araç çağırmada güvenilirliği düşük, ilk yükleme ve RAM maliyeti yüksek. **Karar: MVP'de yok, LATER deneyi.** Offline ihtiyaç LocalCommandParser ile karşılanır.

---

## 4. Gemini istemcisi

**Seçim:** OkHttp + kotlinx.serialization ile ince REST istemcisi (`v1beta/models/{model}:generateContent`, `x-goog-api-key` başlığı).

**Gerekçe:** Bağımlılık az, function calling JSON'u tam kontrol altında, Firebase projesi gerektirmez, kullanıcı kendi AI Studio anahtarını girer.

**Elenenler:** Firebase AI Logic SDK (Firebase projesi ve `google-services.json` gerektirir; tek kişilik sideload uygulama için gereksiz karmaşıklık). Google GenAI Java SDK (Android için ağır bağımlılık zinciri; doğrulanmadı).

**LATER:** Gemini Live API (gerçek zamanlı ses-ses modelleri) asistanı çok daha doğal hale getirebilir; ancak sürekli bağlantı, maliyet ve offline-first ilkesiyle çelişir. Phase 4 sonrası "Online sohbet modu" olarak değerlendirilecek.

---

## 5. Metni sese çevirme (TTS)

**Seçim:** Android `TextToSpeech`, Türkçe yerel ses. Cihazda iki motor var: Samsung TTS (`com.samsung.SMT`, sistemde öncelikli) ve Google TTS (Türkçe paketi yüklü). Uygulama motoru `TextToSpeech(context, listener, enginePackage)` ile açıkça seçer; ayarlardan değiştirilebilir. Varsayılan, Phase 2'deki dinleme testinden sonra belirlenecek. Offline, ücretsiz, düşük gecikme.

**LATER:** Gemini TTS modelleri (daha doğal ses, internet gerekir) opsiyonel "yüksek kalite ses" ayarı olarak.

---

## 6. VAD

**Seçim:** Silero VAD (ONNX, küçük model) — doğrulanacak; alternatif olarak WebRTC VAD'in Android portu.
**Kriter:** 16 kHz'de 30 ms çerçeve başına <1 ms CPU, APK'ya <5 MB etki. İkisi Phase 2'de kıyaslanacak; daha az bağımlılık getiren seçilecek.

---

## 7. Uygulama altyapısı

| Konu | Seçim | Not |
|---|---|---|
| Dil | Kotlin | — |
| UI | Jetpack Compose + Material 3 | — |
| Mimari | MVVM + tek yönlü veri akışı (StateFlow) | ViewModel'ler UI durumunu tutar; servis katmanı UI'dan bağımsız |
| DI | Başlangıçta manuel `AppContainer` | Hilt ancak bağımlılık sayısı büyürse; erken karmaşıklık istemiyoruz |
| Veritabanı | Room | Hafıza, konuşma geçmişi, listeler, notlar |
| Ayarlar | DataStore (Preferences) | — |
| Gizli anahtar | Android Keystore (AES-GCM) ile şifrelenmiş değer DataStore'da | `security-crypto` kütüphanesi kullanımdan kaldırıldığı için tercih edilmedi |
| Ağ | OkHttp | — |
| Serileştirme | kotlinx.serialization | — |
| Asenkron | Coroutines + Flow | — |
| Build | Gradle Kotlin DSL, version catalog (`libs.versions.toml`) | — |
| minSdk / compileSdk / targetSdk | **33 / 36 / 36** | Cihaz API 36 (doğrulandı). SDK 36 bilgisayarda kurulu. minSdk 33 yeni API'leri koşulsuz kullanmayı sağlar |
| ABI | Sadece `arm64-v8a` | Cihaz arm64; APK boyutu küçülür (depolama kısıtı) |
| Gradle JDK | Android Studio'nun JBR'si (OpenJDK 25) | Gradle ve AGP sürümü bu JDK'yı destekleyen güncel kararlı sürümler seçilecek; uyumsuzluk olursa JDK 21 kurulacak (Phase 2'de doğrulanacak) |
| Model dosyaları | Vosk Türkçe küçük modeli APK `assets` içinde (~35 MB) | İnternetsiz ilk kurulum için. Boş alan < 500 MB ise model açılmaz, sadece sistem STT kullanılır |
| Modül | Tek `app` modülü, paket bazlı katmanlar | Büyüdükçe bölünür |
| Test | JUnit + Turbine (Flow), LocalCommandParser için tablo testleri | Cihaz testleri `adb` ile |

---

## 8. Phase 1 soruları — mevcut cevaplar

| # | Soru | Cevap (taslak) |
|---|---|---|
| 1 | Arka planda sürekli uyandırma nasıl? | Mikrofon tipli foreground service + VAD + Vosk gramer modu. Servis yalnızca muaf durumlarda başlatılabilir (ön plan, varsayılan asistan, bildirim/widget). Bir kez başladıktan sonra çalışır; Samsung uyku listesinden çıkarılmalı. |
| 2 | Türkçe offline STT için en iyi seçenek? | Kısa vadede: sistem tanıyıcının on-device Türkçe desteği (varsa), yoksa Vosk küçük Türkçe. Daha yüksek doğruluk gerekirse Whisper small TR (LATER). |
| 3 | Offline yapay zekâ mümkün mü? | Kısmen. Komut anlama offline (kural tabanlı). Serbest sohbet ve çok adımlı planlama Gemini ile online. Yerel LLM LATER deneyi. |
| 4 | Telefon hangi modelleri çalıştırır? | 8 GB RAM / Exynos 2400e: Vosk küçük modeller rahat; Whisper small mümkün ama gecikmeli; 1–3B 4-bit LLM çalışır ama RAM baskısı yaratır. |
| 5 | WhatsApp işlemleri nasıl? | Gönderme: sohbeti hazır metinle açma + sesli onay + Accessibility ile "Gönder". Okuma/yanıt: bildirim dinleyici + RemoteInput. Resmi bir WhatsApp kişisel API'si yok. |
| 6 | YouTube ve Spotify kontrolü? | Arama/başlatma Intent ve deep link ile; oynatma kontrolü MediaSession ile; "ilk videoyu oynat" Accessibility veya YouTube Data API ile. |
| 7 | Android kısıtları? | Arka plandan mikrofon servisi başlatma yasağı, BOOT_COMPLETED kısıtı, DSP hotword erişimi yok, Wi-Fi/Bluetooth doğrudan kontrol yok (panel açılır), sideload uygulamada Accessibility için kısıtlı ayar onayı. |
| 8 | Pil optimizasyonu? | VAD kapısı, kullanıcı seçimli wake word saatleri, tek AudioRecord, ölçüm hedefi saatte ≤ %1–1,5. |
| 9 | Yeniden başlatma sonrası? | Wake word otomatik dönmez; "Asistanı başlat" bildirimi + varsayılan asistan rolüyle başlatma denemesi (doğrulanacak). Buton ve asistan kısayolu her zaman çalışır. |
| 10 | Ekran kapalıyken neler çalışır? | Arama, alarm/zamanlayıcı, ses, fener, medya kontrolü, bildirim okuma, TTS yanıtı. Uygulama açma ve Accessibility işlemleri için ekran uyandırılır (kilit olmadığı için ek adım gerekmez). |

---

## 9. Lisans özeti

| Bileşen | Lisans |
|---|---|
| Vosk + Türkçe küçük model | Apache 2.0 |
| Silero VAD | MIT |
| OkHttp, kotlinx.serialization, AndroidX | Apache 2.0 |
| Gemini API | Google API kullanım şartları (kullanıcının kendi anahtarı) |

Kişisel kullanım için tamamı uygundur.
