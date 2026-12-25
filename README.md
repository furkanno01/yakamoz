# 🌙 Yakamoz

**Türkçe, gizliliğe önem veren, Siri benzeri kişisel sesli asistan (Android).**

Yakamoz; telefonunu sesle yönetmeni, sohbet etmeni ve günlük işlerini halletmeni sağlar. Basit komutlar (fener, alarm, müzik, arama…) **internetsiz ve telefonun içinde** çözülür; yalnızca serbest sohbet ve karmaşık istekler seçtiğin yapay zekâya (Claude, Gemini ya da Groq) gider.

> *English:* Yakamoz is a privacy-minded, Turkish-language voice assistant for Android. Simple commands run fully on-device; only free-form requests go to the AI provider you choose (Claude, Gemini or Groq) with your own API key.

---

## ✨ Neler yapabilir?

| Alan | Örnek |
|---|---|
| 📞 Arama ve mesaj | "Annemi ara", "Ahmet'e WhatsApp'tan geliyorum yaz", "Son mesajları oku" |
| 🎵 Müzik | "Spotify'dan Tarkan çal", "Sonraki şarkı", "Sesi yüzde 30 yap" |
| ⏰ Alarm ve hatırlatma | "Yarın 7'ye alarm kur", "Hafta içi 6 buçukta uyandır", "Alarmı ertele", "10 dakika sonra keki hatırlat", "Her akşam 9'da ilacı hatırlat", "Alarmı kapat" |
| 📝 Liste, not, takvim | "Alışveriş listesine süt ekle", "Bugün takvimimde ne var" |
| 🌤️ Bilgi | "Hava nasıl", "Haberleri oku", "Dolar kaç", "Maç kaç kaç" (web araması) |
| 🔔 Bildirimler | "Bildirimlerimi özetle" |
| 📷 Kamerayla sor | Fotoğraf çek → "Bu bitki ne?", "Bu menüyü çevir" |
| 🧠 Hafıza ve rutinler | "Bunu hatırla: …", "İyi geceler dediğimde alarmı 7'ye kur" |
| ⚡ Olay rutinleri | "Kulaklığı takınca müzik çal", "Şarja takınca alarmı kur", "Arabaya binince eve yol tarifi ver" |
| 🚗 Sürüş modu ve Android Auto | Kısa cevaplar, gelen mesajı sorma, Android Auto'da Yakamoz'a mesajla komut |
| 🧮 Anında, internetsiz | "2450'nin yüzde 18'i kaç", "1200 TL'ye KDV ekle", "Yılbaşına kaç gün kaldı", "Yazı tura at" |
| ↩️ Geri al | "Geri al" (liste, not, hatırlatma, ses, parlaklık, hafıza), "Tekrar et" |
| 💬 Sohbet | Fıkra, tarif, hesap, tavsiye… |

Ayrıca: "Hey Yakamoz" ile uyandırma (çevrimdışı), yan tuş / kulaklık tuşu / hızlı ayarlar düğmesi, ana ekran widget'ı, başka uygulamadayken ekranın altında beliren konuşma balonu ve "Neler yapabilirsin?" komutu.

## 🔒 Gizlilik

- Uyandırma kelimesi telefonda, çevrimdışı ([Vosk](https://alphacephei.com/vosk/)) dinlenir; **ses kaydı saklanmaz**.
- Yerel komutlar internete hiç çıkmaz.
- Yapay zekâya yalnızca anlaşılamayan cümle, son birkaç mesaj ve **soruyla ilgili** hafıza kayıtları gider. Telefon numaraları gönderilmez.
- API anahtarları telefonda **Android Keystore ile şifreli** saklanır; kodda ya da depoda anahtar yoktur.
- Mesaj göndermek, kayıt silmek gibi işlemler **30 saniyelik sesli/ekran onayı** ister.
- Erişilebilirlik izni isteğe bağlıdır: yalnızca WhatsApp'ta ilk mesajı göndermek, Spotify'da şarkı seçmek ve Saat uygulamasındaki eski alarmları kapatmak için, yalnızca komut verdiğinde kullanılır. Yakamoz'un kendi alarmları için gerekmez.
- Konuşma geçmişi saklama süresi ayarlanabilir (hiç / 1 hafta / 1 ay). Okunan mesaj içerikleri diske yazılmaz.

Ayrıntılar: [docs/SECURITY.md](docs/SECURITY.md)

## 📱 Gereksinimler

- Android 13 veya üstü, 64 bit ARM telefon (Samsung Galaxy S24 FE üzerinde geliştirildi ve test edildi)
- En az bir yapay zekâ anahtarı (serbest sohbet için; temel komutlar anahtarsız da çalışır):
  - **Gemini** — ücretsiz katmanı var: [aistudio.google.com](https://aistudio.google.com)
  - **Claude** — kullandıkça öde: [platform.claude.com](https://platform.claude.com) (Haiku modeliyle genelde ayda 1 $'ın altında)
  - **Groq** — isteğe bağlı: [console.groq.com](https://console.groq.com)

## 🚀 Kurulum

1. [Releases](../../releases) sayfasından son `Yakamoz-x.y.z.apk` dosyasını indir ve kur (bilinmeyen kaynaklardan yüklemeye izin vermen gerekir).
   **Resmî APK yalnızca bu sayfadan dağıtılır.** Başka yerden indirilen APK'lara güvenme.
2. Uygulamayı aç, istenen izinleri ver.
3. **Ayarlar → Sen:** adını yaz.
4. **Ayarlar → Yapay zekâ:** anahtarını yapıştır (sıra: Claude → Groq → Gemini; biri hata verirse sıradakine geçilir).
5. **Ayarlar → İzinler:** erişilebilirlik ve bildirim erişimini aç (önce *Uygulama bilgisi → ⋮ → Kısıtlı ayarlara izin ver*).
6. İstersen **Ayarlar → Uyandırma** kısmından "Hey Yakamoz"u aç ve telefonun *varsayılan dijital asistan* ayarından Yakamoz'u seç.

**Android Auto için:** Android Auto ayarları → *Sürüm* satırına 10 kez dokun → ⋮ → *Geliştirici ayarları* → *Bilinmeyen kaynaklar*.

## 🛠️ Kaynaktan derleme

1. [Android Studio](https://developer.android.com/studio)'yu kur ve bu klasörü aç (Gradle Wrapper'ı Android Studio kendisi hazırlar).
2. *Run* ile telefona debug sürümünü kur.
3. İmzalı sürüm için isteğe bağlı olarak `signing/keystore.properties` ve `signing/asistan-release.jks` oluştur (bu klasör git'e girmez):
   ```properties
   storePassword=...
   keyAlias=...
   keyPassword=...
   ```

Teknoloji: Kotlin, Jetpack Compose (Material 3), Vosk (uyandırma), Android SpeechRecognizer, Gemini/Claude/Groq REST API'leri. Harici kütüphane çok az; mimari için [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

```
app/src/main/java/.../
├── nlu/          Yerel Türkçe komut ayrıştırıcı (internetsiz)
├── tools/        Araçlar (arama, alarm, müzik…) ve onay politikası
├── gemini/       Gemini, Claude, Groq istemcileri
├── conversation/ Konuşma akışı
├── voice/        Ses tanıma ve konuşma (TTS)
├── wakeword/     "Hey Yakamoz" (Vosk)
├── context/      Olay rutinleri, sürüş modu
├── car/          Android Auto sohbeti
├── memory/       Hafıza ve rutinler
└── ui/           Arayüz ("Gece Işığı" teması)
```

## ⚠️ Not

Bu kişisel bir proje olarak başladı; özellikle Samsung (One UI) telefonlarda denendi. Erişilebilirlikle yapılan işler (alarm kapatma, WhatsApp, Spotify) diğer markalarda farklı davranabilir. Hata bildirimleri ve öneriler için *Issues* kullanabilirsin; destek garantisi verilmez.

## 📄 Lisans

[MIT](LICENSE)
