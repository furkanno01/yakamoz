package com.furkan.asistan.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.furkan.asistan.R
import com.furkan.asistan.gemini.GeminiClient
import com.furkan.asistan.integration.AssistantAccessibilityService
import com.furkan.asistan.integration.NotificationReader
import com.furkan.asistan.ui.components.IconChip
import com.furkan.asistan.ui.components.SectionCard
import com.furkan.asistan.ui.components.Segmented
import com.furkan.asistan.ui.components.Tag
import com.furkan.asistan.ui.theme.G
import com.furkan.asistan.voice.Speaker

@Composable
fun ScreenHeader(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconChip(R.drawable.ic_back, "Geri", onBack)
        Spacer(Modifier.width(14.dp))
        Text(title, fontSize = 30.sp, fontWeight = FontWeight.Bold, color = G.Text)
    }
}

@Composable
fun Hint(text: String) = Text(text, fontSize = 12.sp, lineHeight = 17.sp, color = G.TextMuted)

@Composable
fun SettingRow(title: String, sub: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Switch) { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontSize = 15.sp, color = G.Text)
            sub?.let { Text(it, fontSize = 12.sp, color = G.TextMuted) }
        }
        Switch(checked, onChange, colors = SwitchDefaults.colors(
            checkedThumbColor = G.Bg, checkedTrackColor = G.Mint, uncheckedThumbColor = G.TextMuted, uncheckedTrackColor = G.SurfaceHigh, uncheckedBorderColor = G.Outline))
    }
}

@Composable
fun ActionLink(text: String, color: Color = G.Blue, onClick: () -> Unit) {
    Text(text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = color,
        modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(G.SurfaceHigh).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp))
}

@Composable
fun geceFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = G.Blue, unfocusedBorderColor = G.Outline, focusedLabelColor = G.Blue, unfocusedLabelColor = G.TextMuted,
    focusedTextColor = G.Text, unfocusedTextColor = G.Text, cursorColor = G.Blue,
    focusedContainerColor = G.SurfaceHigh, unfocusedContainerColor = G.SurfaceHigh
)

@Composable
fun ChoiceRow(label: String, selected: Boolean, accent: Color = G.Blue, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (selected) G.SurfaceHigh else Color.Transparent)
            .clickable(role = Role.RadioButton, onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(20.dp).clip(CircleShape).background(if (selected) accent else G.Outline), contentAlignment = Alignment.Center) {
            Box(Modifier.size(if (selected) 8.dp else 14.dp).clip(CircleShape).background(if (selected) G.Bg else G.Surface))
        }
        Spacer(Modifier.width(12.dp))
        Text(label, fontSize = 14.sp, color = if (selected) G.Text else G.TextSoft)
    }
}

@Composable
fun SettingsScreen(vm: AssistantViewModel, onBack: () -> Unit) {
    val state by vm.state.collectAsState()
    val s = state.s
    val ctx = LocalContext.current
    fun open(i: Intent) { runCatching { ctx.startActivity(i) } }
    val appDetails: () -> Unit = { open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))) }

    var ttsEngines by remember { mutableStateOf(Speaker.installedEngines(ctx)) }
    LaunchedEffect(Unit) { val base = Speaker.installedEngines(ctx); Speaker.loadTurkishVoices(ctx) { ttsEngines = base + it } }
    var engine by remember { mutableStateOf(s.ttsEngine) }
    var model by remember { mutableStateOf(s.model) }
    var phrase by remember { mutableStateOf(s.wakePhrase) }
    var geminiKey by remember { mutableStateOf("") }
    var groqKey by remember { mutableStateOf("") }
    var claudeKey by remember { mutableStateOf("") }
    var showAllVoices by remember { mutableStateOf(false) }
    var showModels by remember { mutableStateOf(false) }
    var listenOnOpen by remember { mutableStateOf(vm.listenOnOpen) }
    var days by remember { mutableStateOf(vm.historyDays()) }

    Column(Modifier.fillMaxSize().background(G.Bg).statusBarsPadding().navigationBarsPadding().imePadding()) {
        ScreenHeader("Ayarlar", onBack)
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // SEN
            item {
                var name by remember { mutableStateOf(s.userName) }
                SectionCard(R.drawable.ic_person, G.Lilac, G.LilacBg, "Sen") {
                    Hint("Yakamoz sana bu adla hitap eder (ana ekran, selamlaşma, yapay zekâ). Boş bırakırsan adsız konuşur.")
                    OutlinedTextField(name, { name = it }, label = { Text("Adın") }, singleLine = true,
                        colors = geceFieldColors(), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth())
                    if (name.trim() != s.userName) ActionLink("Kaydet") { vm.saveUserName(name) }
                    var city by remember(s.homeCity) { mutableStateOf(s.homeCity) }
                    OutlinedTextField(city, { city = it }, label = { Text("Şehrin (hava durumu için)") }, singleLine = true,
                        colors = geceFieldColors(), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth())
                    if (city.trim() != s.homeCity) ActionLink("Şehri kaydet") { vm.saveHomeCity(city) }
                }
            }
            // SES
            item {
                SectionCard(R.drawable.ic_volume, G.Blue, G.BlueBg, "Ses") {
                    Hint("Bir sese dokun, sonra \"Sesi dene\". Gemini sesleri en doğal olanlar (internet gerekir; olmazsa telefon sesine döner).")
                    val list = if (showAllVoices) ttsEngines else ttsEngines.take(5).let { l -> if (l.none { it.first == engine }) l + ttsEngines.filter { it.first == engine } else l }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        list.forEach { (pkg, label) ->
                            ChoiceRow(label, engine == pkg) { engine = pkg; vm.saveSettings(null, model, pkg) }
                        }
                    }
                    if (ttsEngines.size > 5) Text(if (showAllVoices) "Daha az göster" else "Tüm sesler (${ttsEngines.size})", fontSize = 13.sp, color = G.Blue,
                        modifier = Modifier.clickable { showAllVoices = !showAllVoices }.padding(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionLink("Sesi dene") { vm.saveSettings(null, model, engine); vm.testVoice() }
                        ActionLink("Türkçe tanıma kontrolü", G.TextSoft) { vm.checkSpeechSupport() }
                    }
                    s.diagnostic?.let { Text(it, fontSize = 13.sp, color = G.TextSoft) }
                }
            }
            // UYANDIRMA
            item {
                SectionCard(R.drawable.ic_headset, G.Mint, G.MintBg, "Uyandırma ve tuşlar",
                    trailing = { if (s.wakeEnabled) Tag("Açık", G.Mint, G.MintBg) else Tag("Kapalı", G.TextMuted, G.SurfaceHigh) }) {
                    SettingRow("Sesle uyandır (\"${s.wakePhrase.replaceFirstChar { it.titlecase() }}\")", "Arka planda dinler; ham ses kaydedilmez", s.wakeEnabled) { vm.setWakeEnabled(it, phrase) }
                    OutlinedTextField(phrase, { phrase = it }, label = { Text("Uyandırma ifadesi") }, singleLine = true,
                        colors = geceFieldColors(), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth())
                    if (phrase.trim() != s.wakePhrase) ActionLink("İfadeyi kaydet") { vm.saveWakePhrase(phrase) }
                    s.wakeStatus?.let { Text(it, fontSize = 12.sp, color = G.TextSoft) }
                    SettingRow("Açılınca hemen dinle", "Yan tuş / kısayolla açınca mikrofon hemen açılır", listenOnOpen) { listenOnOpen = it; vm.listenOnOpen = it }
                    var floating by remember { mutableStateOf(com.furkan.asistan.AppContainer.settings.floatingOrb) }
                    SettingRow("Konuşma balonu", "Başka uygulamadayken duyduğunu ve cevabı ekranın altında gösterir", floating) {
                        floating = it; com.furkan.asistan.AppContainer.settings.floatingOrb = it
                    }
                    Hint("Yan tuş: Ayarlar → Gelişmiş özellikler → Yan tuş → Çift bas → Asistan. Kulaklık takılıysa mikrofonu otomatik kullanılır.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!Settings.canDrawOverlays(ctx)) ActionLink("Üstte gösterme izni") {
                            open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")))
                        }
                        ActionLink("Pil kısıtlamasını kaldır", G.TextSoft) {
                            open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
                        }
                    }
                }
            }
            // ARABA VE OTOMATİK RUTİNLER
            item {
                val st = com.furkan.asistan.AppContainer.settings
                var driving by remember { mutableStateOf(st.drivingMode) }
                var announce by remember { mutableStateOf(st.driveAnnounce) }
                var carName by remember { mutableStateOf(st.carBtName) }
                SectionCard(R.drawable.ic_routine, G.Amber, G.AmberBg, "Araba ve otomatik rutinler") {
                    SettingRow("Sürüş modu", "Arabaya binince kısa cevaplar ve Android Auto sohbeti", driving) { driving = it; st.drivingMode = it }
                    if (driving) SettingRow("Gelen mesajı sor", "\"Annen mesaj gönderdi, okuyayım mı?\"", announce) { announce = it; st.driveAnnounce = it }
                    OutlinedTextField(carName, { carName = it }, label = { Text("Arabanın Bluetooth adı (isteğe bağlı)") }, singleLine = true,
                        colors = geceFieldColors(), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth())
                    if (carName.trim() != st.carBtName) ActionLink("Kaydet") { st.carBtName = carName }
                    Hint("Android Auto bağlanınca ad kendiliğinden öğrenilir. Android Auto'da Yakamoz sohbetinin görünmesi için bir kere: Ayarlar → Uygulamalar → Android Auto → Android Auto'yu yapılandır → sürüm numarasına 10 kez dokun → ⋮ → Geliştirici ayarları → Bilinmeyen kaynaklar.")
                    ActionLink("Araba sohbetini şimdi dene") { com.furkan.asistan.car.CarChat.start(ctx) }
                    Hint("Olay rutinleri sesle kurulur: \"Kulaklığı takınca müzik çal\", \"Şarja takınca alarmı 7'ye kur\", \"Arabaya binince eve yol tarifi ver\". Bunlar için \"Hey Yakamoz\" açık olmalı (uygulama arka planda çalışsın).")
                }
            }
            // YAPAY ZEKA
            item {
                SectionCard(R.drawable.ic_spark, G.Lilac, G.LilacBg, "Yapay zekâ") {
                    Hint("Sıra: Claude → Groq → Gemini. Anahtarı girilen ilk sağlayıcı kullanılır; hata verirse sıradakine geçilir. Basit komutlar (fener, alarm, müzik…) yapay zekâya hiç gitmez.")
                    KeyBlock("Claude anahtarı (kullandıkça öde)", s.claudeKeyMasked, claudeKey, { claudeKey = it },
                        onSave = { vm.saveClaudeKey(claudeKey.trim()); claudeKey = "" }, onClear = { vm.clearClaudeKey() })
                    Text("Claude modeli", fontSize = 15.sp, color = G.Text)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        com.furkan.asistan.gemini.ClaudeClient.MODELS.forEach { (id, name, desc) ->
                            ChoiceRow("$name — $desc", s.claudeModel == id, G.Lilac) { vm.setClaudeModel(id) }
                        }
                    }
                    Hint("Anahtar: platform.claude.com → API Keys. Console'da aylık harcama limiti koyabilirsin. Claude Pro aboneliği API'yi kapsamaz.")
                    KeyBlock("Gemini anahtarı", s.apiKeyMasked, geminiKey, { geminiKey = it },
                        onSave = { vm.saveSettings(geminiKey.trim(), model, engine); geminiKey = "" }, onClear = { vm.clearApiKey() })
                    KeyBlock("Groq anahtarı (isteğe bağlı)", s.groqKeyMasked, groqKey, { groqKey = it },
                        onSave = { vm.saveGroqKey(groqKey.trim()); groqKey = "" }, onClear = { vm.clearGroqKey() })
                    Hint("Groq isteğe bağlı. console.groq.com")
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { showModels = !showModels }) {
                        Column(Modifier.weight(1f)) {
                            Text("Gemini modeli", fontSize = 15.sp, color = G.Text)
                            Text((if (model.isEmpty()) "Otomatik" else model) + (s.lastModel?.let { " · son çalışan: $it" } ?: ""), fontSize = 12.sp, color = G.TextMuted)
                        }
                        Icon(painterResource(R.drawable.ic_chevron), null, tint = G.TextMuted, modifier = Modifier.size(20.dp))
                    }
                    if (showModels) {
                        val opts = listOf("") + s.availableModels.ifEmpty { GeminiClient.DEFAULT_MODELS }
                        opts.forEach { m -> ChoiceRow(if (m.isEmpty()) "Otomatik (önerilen)" else m, model == m, G.Lilac) { model = m; vm.saveSettings(null, m, engine) } }
                        ActionLink("Anahtarımın modellerini getir") { vm.fetchModels() }
                        s.modelStatus?.let { Text(it, fontSize = 12.sp, color = G.TextSoft) }
                    }
                }
            }
            // İZİNLER
            item {
                val accOn = remember { AssistantAccessibilityService.isEnabled(ctx) }
                val notifOn = remember { NotificationReader.isEnabled(ctx) }
                SectionCard(R.drawable.ic_shield, G.Amber, G.AmberBg, "İzinler") {
                    PermRow("Erişilebilirlik", "WhatsApp'ta ilk mesaj, Spotify'da şarkı seçme, Saat uygulamasındaki eski alarmlar", accOn)
                    if (!accOn) {
                        Hint("1) Uygulama bilgisi → ⋮ → \"Kısıtlı ayarlara izin ver\"\n2) Erişilebilirlik → Yüklü uygulamalar → \"Yakamoz otomasyonu\" → Aç")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionLink("Uygulama bilgisi", G.TextSoft, appDetails)
                            ActionLink("Erişilebilirlik") { open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                        }
                    }
                    PermRow("Bildirim erişimi", "Mesaj okuma, müzik kontrolü", notifOn)
                    if (!notifOn) ActionLink("Bildirim erişimini aç") { open(NotificationReader.settingsIntent()) }
                    PermRow("Üstte gösterme", "Uygulama kapalıyken arama/alarm açma, konuşma balonu", Settings.canDrawOverlays(ctx))
                    ActionLink("Tüm uygulama izinleri", G.TextSoft, appDetails)
                }
            }
            // GİZLİLİK
            item {
                SectionCard(R.drawable.ic_lock, G.Rose, G.RoseBg, "Gizlilik") {
                    Text("Konuşma kaydı", fontSize = 15.sp, color = G.Text)
                    Segmented(listOf("Kaydetme", "1 hafta", "1 ay"), listOf(0, 7, 30).indexOf(days).coerceAtLeast(0), G.Rose, G.Bg) { i ->
                        days = listOf(0, 7, 30)[i]; vm.setHistoryDays(days)
                    }
                    Hint("Okunan mesaj içerikleri hiç kaydedilmez. Ses kaydı saklanmaz. Yerel komutlar internetsiz çalışır; anlaşılmayan cümleler son birkaç mesajla birlikte yapay zekâya gönderilir. Telefon numaraları gönderilmez.")
                }
            }
            // HAKKINDA
            item {
                SectionCard(R.drawable.ic_spark, G.Blue, G.BlueBg, "Hakkında",
                    trailing = { Tag("Sürüm ${com.furkan.asistan.support.Diagnostics.version(ctx)}", G.Blue, G.BlueBg) }) {
                    Hint("Bir şey çalışmazsa hemen ardından bu düğmeye bas; uygulamanın günlüğünü tek dosyada paylaşır. Dosyada söylediğin komutlardan ve kişi adlarından izler olabilir; kime gönderdiğine dikkat et. Kendiliğinden hiçbir yere gönderilmez.")
                    ActionLink("Sorun bildir (günlüğü paylaş)") { vm.shareLog { open(it) } }
                }
            }
        }
    }
}

@Composable
private fun PermRow(title: String, sub: String, on: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = G.Text)
            Text(sub, fontSize = 12.sp, color = G.TextMuted)
        }
        if (on) Tag("Açık", G.Mint, G.MintBg) else Tag("Kapalı", G.Rose, G.RoseBg)
    }
}

@Composable
private fun KeyBlock(title: String, masked: String, value: String, onChange: (String) -> Unit, onSave: () -> Unit, onClear: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), fontSize = 15.sp, color = G.Text)
            if (masked == "girilmedi" || masked.isBlank()) Tag("Yok", G.TextMuted, G.SurfaceHigh) else Tag(masked, G.Mint, G.MintBg)
        }
        OutlinedTextField(value, onChange, label = { Text("Yeni anahtar yapıştır") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), colors = geceFieldColors(), shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (value.isNotBlank()) ActionLink("Kaydet", onClick = onSave)
            if (masked != "girilmedi" && masked.isNotBlank()) ActionLink("Sil", G.Rose, onClear)
        }
    }
}
