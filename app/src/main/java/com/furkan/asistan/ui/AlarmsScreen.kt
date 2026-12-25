package com.furkan.asistan.ui

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.furkan.asistan.AppContainer
import com.furkan.asistan.R
import com.furkan.asistan.alarm.Alarm
import com.furkan.asistan.alarm.AlarmTime
import com.furkan.asistan.alarm.Alarms
import com.furkan.asistan.alarm.SnoozeStore
import com.furkan.asistan.ui.components.Banner
import com.furkan.asistan.ui.components.IconChip
import com.furkan.asistan.ui.components.ReplyCard
import com.furkan.asistan.ui.components.SectionCard
import com.furkan.asistan.ui.components.Segmented
import com.furkan.asistan.ui.theme.G
import kotlinx.coroutines.delay

/** Ana ekranda sıradaki alarm ("⏰ Yarın 07:00"); alarm yoksa küçük bir alarm düğmesi */
@Composable
fun NextAlarmChip(onClick: () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    val v by Alarms.version.collectAsState()
    val s by SnoozeStore.changes.collectAsState()
    val now = System.currentTimeMillis()
    val text = remember(v, s) {
        val a = Alarms.next(ctx); val z = SnoozeStore.current(ctx)?.at
        when {
            z != null && z > now && z < (a?.at ?: Long.MAX_VALUE) -> "Ertelendi"
            a != null -> "${AlarmTime.dayText(a.at, now).replaceFirstChar { it.titlecase(java.util.Locale.forLanguageTag("tr-TR")) }} ${a.hm}"
            else -> "Alarm"
        }
    }
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(if (text == "Alarm") G.Surface else G.AmberBg)
            .clickable(role = Role.Button, onClickLabel = "Alarmlar", onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        val c = if (text == "Alarm") G.TextMuted else G.Amber
        Icon(painterResource(R.drawable.ic_alarm), null, tint = c, modifier = Modifier.size(16.dp))
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = c)
    }
}

@Composable
fun AlarmSummaryCard(text: String, source: String, onOpen: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ReplyCard(text, source, false)
        ActionLink("Alarmları düzenle", G.Amber, onOpen)
    }
}

@Composable
fun AlarmsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext
    val version by Alarms.version.collectAsState()
    val snoozeV by SnoozeStore.changes.collectAsState()
    val list = remember(version) { Alarms.all(app) }
    val snoozed = remember(snoozeV) { SnoozeStore.current(app) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(15_000) } }
    var editing by remember { mutableStateOf<Alarm?>(null) }
    var adding by remember { mutableStateOf(false) }
    var own by remember { mutableStateOf(AppContainer.settings.ownAlarms) }
    var sound by remember { mutableStateOf(Alarms.sound(app)) }
    var gradual by remember { mutableStateOf(Alarms.gradual(app)) }
    var briefing by remember { mutableStateOf(Alarms.briefing(app)) }
    var testNote by remember { mutableStateOf<String?>(null) }
    fun open(i: Intent) { runCatching { ctx.startActivity(i) } }

    Column(Modifier.fillMaxSize().background(G.Bg).statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader("Alarmlar", onBack)
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            warnings(app).forEach { w -> item(key = w.text) { Banner(w.text, action = w.action, onAction = { w.intent?.let { open(it) } }) } }
            snoozed?.takeIf { it.at > now }?.let { s ->
                item(key = "snooze") { Banner("Ertelenen ${s.hm} alarmı ${AlarmTime.inText(s.at, now)} çalacak.", action = "İptal", onAction = { SnoozeStore.cancel(app) }) }
            }
            if (adding || editing != null) item(key = "edit") {
                AlarmEditor(editing, onCancel = { adding = false; editing = null }) { h, m, days, label ->
                    val t = System.currentTimeMillis()
                    val at = if (days != 0) AlarmTime.next(h, m, days, t) else AlarmTime.once(h, m, null, t)
                    editing?.let { Alarms.put(app, it.copy(hour = h, minute = m, days = days, at = at, label = label, enabled = true)) } ?: Alarms.add(app, h, m, at, days, label)
                    adding = false; editing = null
                }
            } else item(key = "add") {
                Text("+  Alarm ekle", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = G.Bg, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(G.Amber).clickable(role = Role.Button) { adding = true }.padding(15.dp))
            }
            if (list.isEmpty()) item(key = "empty") {
                Text("Kurulu alarm yok. \"Yarın 7'ye alarm kur\" ya da \"Hafta içi 7 buçukta uyandır\" de.", fontSize = 14.sp, lineHeight = 20.sp, color = G.TextMuted, modifier = Modifier.padding(8.dp))
            }
            items(list, key = { it.id }) { a ->
                Row(
                    Modifier.fillMaxWidth().animateItem().clip(RoundedCornerShape(24.dp)).background(G.Surface)
                        .clickable(onClickLabel = "Düzenle") { adding = false; editing = a }.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(a.hm, fontSize = 34.sp, fontWeight = FontWeight.Light, color = if (a.enabled) G.Text else G.TextFaint)
                        val sub = listOf(if (a.days != 0) AlarmTime.daysText(a.days) else AlarmTime.dayText(a.at, now), a.label,
                            if (a.enabled) AlarmTime.inText(a.at, now) else "kapalı").filter { it.isNotBlank() }.joinToString(" · ")
                        Text(sub, fontSize = 13.sp, color = G.TextMuted)
                    }
                    Switch(a.enabled, { Alarms.setEnabled(app, a, it) }, colors = SwitchDefaults.colors(
                        checkedThumbColor = G.Bg, checkedTrackColor = G.Amber, uncheckedThumbColor = G.TextMuted, uncheckedTrackColor = G.SurfaceHigh, uncheckedBorderColor = G.Outline))
                    Box(Modifier.padding(start = 10.dp)) { IconChip(R.drawable.ic_trash, "Alarmı sil", { Alarms.delete(app, a.id) }, 40.dp) }
                }
            }
            item(key = "settings") {
                SectionCard(R.drawable.ic_alarm, G.Amber, G.AmberBg, "Alarm ayarları") {
                    SettingRow("Alarmları Yakamoz çalsın", "Açıkken erişilebilirlik gerekmez. Kapalıysa telefonun Saat uygulamasına kurulur", own) { own = it; AppContainer.settings.ownAlarms = it }
                    Text("Alarm sesi", fontSize = 15.sp, color = G.Text)
                    Segmented(listOf("Yakamoz melodisi", "Telefonun sesi"), if (sound == "phone") 1 else 0, G.Amber, G.Bg) { i -> sound = if (i == 1) "phone" else "yakamoz"; Alarms.setSound(app, sound) }
                    SettingRow("Yavaşça yükselsin", "Ses 25 saniyede tam seviyeye çıkar", gradual) { gradual = it; Alarms.setGradual(app, it) }
                    SettingRow("Kapatınca günü özetle", "Sabah alarmını ekrandan kapatınca hava, takvim ve hatırlatmaları okur", briefing) { briefing = it; Alarms.setBriefing(app, it) }
                    ActionLink("10 saniye sonra çal (deneme)", G.Amber) {
                        val t = System.currentTimeMillis() + 10_000
                        val c = java.util.Calendar.getInstance().apply { timeInMillis = t }
                        Alarms.add(app, c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE), t, 0, "Deneme alarmı")
                        testNote = "Ekranı kilitle ve bekle: 10 saniye içinde çalacak."
                    }
                    testNote?.let { Hint(it) }
                    Hint("Alarm 5 dakika boyunca kapatılmazsa kendini 5 dakika erteler (en çok 3 kez). Telefonun kapalıysa ya da Yakamoz \"Durmaya zorla\" ile kapatılmışsa çalmaz.")
                }
            }
        }
    }
}

private class Warn(val text: String, val action: String?, val intent: Intent?)

/** Alarmın duyulmasını ya da görünmesini engelleyebilecek ayarlar */
private fun warnings(c: Context): List<Warn> = buildList {
    val pkg = Uri.parse("package:${c.packageName}")
    val nm = c.getSystemService(NotificationManager::class.java)
    val am = c.getSystemService(AudioManager::class.java)
    if (am.getStreamVolume(AudioManager.STREAM_ALARM) == 0) add(Warn("Telefonunun alarm sesi kapalı; alarm yalnızca titreşir.", "Aç", Intent(Settings.ACTION_SOUND_SETTINGS)))
    if (!nm.areNotificationsEnabled()) add(Warn("Bildirim izni kapalı; çalan alarm ekranda görünmeyebilir.", "Aç",
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName)))
    if (Build.VERSION.SDK_INT >= 34 && !nm.canUseFullScreenIntent()) add(Warn("Alarmın kilit ekranında tam ekran açılması için izin gerekiyor.", "Ver",
        Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg)))
    if (!c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()) add(Warn("Tam zamanlı alarm izni kapalı; alarm gecikebilir.", null, null))
    if (!c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)) add(Warn("Samsung'un uygulamayı uyutmaması için pil kısıtlamasını kaldır.", "Kaldır",
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlarmEditor(old: Alarm?, onCancel: () -> Unit, onSave: (Int, Int, Int, String) -> Unit) {
    val state = rememberTimePickerState(old?.hour ?: 7, old?.minute ?: 0, is24Hour = true)
    var days by remember(old) { mutableIntStateOf(old?.days ?: 0) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(G.Surface).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        TimePicker(state)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AlarmTime.ORDER.forEach { d ->
                val on = days and AlarmTime.bit(d) != 0
                Box(Modifier.size(40.dp).clip(CircleShape).background(if (on) G.Amber else G.SurfaceHigh)
                    .clickable(role = Role.Checkbox, onClickLabel = AlarmTime.shortName(d)) { days = days xor AlarmTime.bit(d) }, contentAlignment = Alignment.Center) {
                    Text(AlarmTime.shortName(d), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (on) G.Bg else G.TextMuted)
                }
            }
        }
        Text(if (days == 0) "Tek seferlik" else AlarmTime.daysText(days).replaceFirstChar { it.titlecase(java.util.Locale.forLanguageTag("tr-TR")) }, fontSize = 13.sp, color = G.TextMuted)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Vazgeç", textAlign = TextAlign.Center, fontSize = 15.sp, color = G.Text, modifier = Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(24.dp))
                .background(G.SurfaceHigh).clickable(role = Role.Button, onClick = onCancel).padding(top = 13.dp))
            Text("Kaydet", textAlign = TextAlign.Center, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = G.Bg, modifier = Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(24.dp))
                .background(G.Amber).clickable(role = Role.Button) { onSave(state.hour, state.minute, days, old?.label.orEmpty()) }.padding(top = 13.dp))
        }
    }
}
