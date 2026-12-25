package com.furkan.asistan.alarm

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.furkan.asistan.ui.components.Orb
import com.furkan.asistan.ui.components.OrbMode
import com.furkan.asistan.ui.theme.G
import com.furkan.asistan.ui.theme.GeceTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Çalan alarm ekranı: kilit ekranının üstünde açılır, ekranı yakar. Kilit açılmadan çalışır; AppContainer kullanmaz. */
class AlarmActivity : ComponentActivity() {
    override fun onStart() { super.onStart(); visible = true }
    override fun onStop() { visible = false; super.onStop() }

    companion object { @Volatile var visible = false; private set }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true); setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Uygulama hep koyu: durum çubuğu simgeleri telefon açık temadayken de beyaz olsun
        val bar = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bar, bar)
        setContent {
            GeceTheme {
                val r by AlarmService.ringing.collectAsState()
                LaunchedEffect(r) { if (r == null) finish() }
                BackHandler { } // yanlışlıkla geri tuşuyla kaybolmasın
                r?.let { AlarmScreen(it, onStop = { AlarmService.dismiss(this) }, onSnooze = { AlarmService.snoozeCurrent(this, it) }) }
            }
        }
    }
}

@Composable
private fun AlarmScreen(r: AlarmService.Ringing, onStop: () -> Unit, onSnooze: (Int) -> Unit) {
    val tr = remember { Locale.forLanguageTag("tr-TR") }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(1000) } }
    Column(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF1B1A3A), G.Bg))).statusBarsPadding().navigationBarsPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(24.dp))
        Text(SimpleDateFormat("EEEE, d MMMM", tr).format(Date(now)).replaceFirstChar { it.titlecase(tr) }, fontSize = 17.sp, color = G.TextSoft)
        Text(SimpleDateFormat("HH:mm", tr).format(Date(now)), fontSize = 92.sp, fontWeight = FontWeight.Light, color = G.Text)
        Text(r.label.ifBlank { if (r.snoozes > 0) "Ertelenen ${r.hm} alarmı" else "Alarm" }.replaceFirstChar { it.titlecase(tr) },
            fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = G.Amber, textAlign = TextAlign.Center)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Orb(OrbMode.Speaking, { 0.6f }, 220.dp) }
        Text("\"Hey Yakamoz\" açıksa \"alarmı kapat\" ya da \"ertele\" de diyebilirsin", fontSize = 13.sp, color = G.TextMuted, textAlign = TextAlign.Center)
        Spacer(Modifier.height(18.dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Big("10 dakika ertele", G.SurfaceHigh, G.Text, 76) { onSnooze(10) }
            Big("Kapat", G.Lilac, Color(0xFF1A1033), 76, onStop)
        }
    }
}

@Composable
private fun Big(text: String, bg: Color, fg: Color, h: Int, onClick: () -> Unit) = Box(
    Modifier.fillMaxWidth().height(h.dp).clip(RoundedCornerShape((h / 2).dp)).background(bg).border(1.dp, G.ConfirmBorder, RoundedCornerShape((h / 2).dp))
        .clickable(role = Role.Button, onClick = onClick),
    contentAlignment = Alignment.Center
) { Text(text, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = fg) }
