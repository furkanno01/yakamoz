package com.furkan.asistan.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.furkan.asistan.R
import com.furkan.asistan.ui.theme.G

/** Kare-yuvarlak ikon zemini */
@Composable
fun IconTile(@DrawableRes icon: Int, tint: Color, bg: Color, size: Dp = 32.dp, iconSize: Dp = 18.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.375f)).background(bg), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null, tint = tint, modifier = Modifier.size(iconSize))
    }
}

/** Üst çubuktaki 44dp ikon düğmesi */
@Composable
fun IconChip(@DrawableRes icon: Int, label: String, onClick: () -> Unit, size: Dp = 44.dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(16.dp)).background(G.Surface)
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Icon(painterResource(icon), label, tint = G.TextSoft, modifier = Modifier.size(22.dp)) }
}

/** "Hey Asistan dinliyor" göstergesi (nabız atan nokta) */
@Composable
fun StatusChip(text: String, active: Boolean) {
    // Nabız yalnızca dinleme açıkken çalışır (kapalıyken boşuna kare çizdirmesin)
    val pulse = if (active) rememberInfiniteTransition(label = "ping").animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "p") else null
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(G.Surface).padding(start = 12.dp, end = 14.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(Modifier.size(8.dp).drawBehind {
            val col = if (active) G.Mint else G.TextFaint
            val p = pulse?.value ?: 0f
            if (active) drawCircle(col.copy(alpha = (1f - p) * 0.6f), radius = size.minDimension / 2 + p * 8.dp.toPx())
            drawCircle(col)
        })
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = G.TextSoft)
    }
}

/** Öneri kartı (ana ekran) — girişte aşağıdan süzülür */
@Composable
fun SuggestionCard(@DrawableRes icon: Int, tint: Color, bg: Color, title: String, hints: List<String>, delayMs: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val a = remember { Animatable(0f) }
    // Örnekler 5 sn'de bir rastgele seçilip sağdan sola kayarak değişir; kartlar birbirinden kaydırmalı başlar
    var idx by remember { mutableIntStateOf(0) }
    LaunchedEffect(hints) {
        if (hints.size < 2) return@LaunchedEffect
        kotlinx.coroutines.delay(2500L + delayMs * 5L)
        while (true) {
            var n: Int
            do { n = kotlin.random.Random.nextInt(hints.size) } while (n == idx)
            idx = n
            kotlinx.coroutines.delay(5000)
        }
    }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(delayMs.toLong()); a.animateTo(1f, tween(650, easing = androidx.compose.animation.core.FastOutSlowInEasing)) }
    Column(
        modifier.graphicsRise(a.value).clip(RoundedCornerShape(22.dp)).background(G.Surface)
            .clickable(role = Role.Button, onClick = onClick).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        IconTile(icon, tint, bg)
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = G.Text)
        AnimatedContent(
            targetState = idx,
            transitionSpec = {
                (slideInHorizontally(tween(550)) { it } + fadeIn(tween(450))) togetherWith
                    (slideOutHorizontally(tween(550)) { -it } + fadeOut(tween(300)))
            },
            modifier = Modifier.fillMaxWidth().clipToBounds(),
            label = "hint"
        ) { i -> Text(hints.getOrElse(i) { "" }, fontSize = 12.sp, color = G.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

fun Modifier.graphicsRise(v: Float): Modifier = this.graphicsLayer { alpha = v; translationY = (1f - v) * 40f }

@Composable
fun UserBubble(text: String) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Text(
            text, fontSize = 15.sp, color = G.Text,
            modifier = Modifier.widthIn(max = 290.dp)
                .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 22.dp, bottomEnd = 6.dp))
                .background(G.UserBubble).padding(horizontal = 16.dp, vertical = 10.dp)
        )
    }
}

@Composable
fun SourceLabel(source: String) {
    if (source.isNotBlank()) Text(source, fontSize = 11.sp, color = G.TextFaint)
}

@Composable
fun ReplyCard(text: String, source: String, isError: Boolean) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 6.dp, topEnd = 24.dp, bottomStart = 24.dp, bottomEnd = 24.dp))
            .background(if (isError) G.RoseBg else G.Surface).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(text, fontSize = 16.sp, lineHeight = 23.sp, color = G.Text)
        SourceLabel(source)
    }
}

@Composable
fun WeatherCard(card: Map<String, String>, source: String) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(G.Surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text("${card["city"]} · ${card["label"] ?: ""}", fontSize = 13.sp, color = G.TextMuted)
                Text("${card["temp"]}°", fontSize = 48.sp, fontWeight = FontWeight.Light, color = G.Text)
                val feel = card["feel"].orEmpty()
                Text(card["desc"].orEmpty().replaceFirstChar { it.titlecase() } + if (feel.isNotEmpty()) " · hissedilen $feel°" else "", fontSize = 14.sp, color = G.TextSoft)
            }
            Icon(painterResource(if ((card["code"]?.toIntOrNull() ?: 3) <= 1) R.drawable.ic_sun else R.drawable.ic_cloud), null, tint = G.Blue, modifier = Modifier.size(52.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("En yüksek ${card["max"]}°", G.SurfaceHigh, G.TextSoft, Modifier.weight(1f))
            Pill("En düşük ${card["min"]}°", G.SurfaceHigh, G.TextSoft, Modifier.weight(1f))
            card["rain"]?.takeIf { it.isNotBlank() }?.let { Pill("Yağış %$it", G.BlueBg, G.Blue, Modifier.weight(1f)) }
        }
        SourceLabel(source)
    }
}

@Composable
fun Pill(text: String, bg: Color, fg: Color, modifier: Modifier = Modifier) {
    Text(text, fontSize = 12.sp, color = fg, modifier = modifier.clip(RoundedCornerShape(14.dp)).background(bg).padding(horizontal = 10.dp, vertical = 8.dp))
}

@Composable
fun MusicCard(card: Map<String, String>, source: String, live: Boolean, onPause: () -> Unit) {
    // Yalnızca son müzik kartı hareket eder; geçmişte kalanlar durur
    val tr = if (live) rememberInfiniteTransition(label = "eq") else null
    val s1 = tr?.animateFloat(0.3f, 1f, infiniteRepeatable(tween(450), RepeatMode.Reverse), label = "e1")
    val s2 = tr?.animateFloat(1f, 0.35f, infiniteRepeatable(tween(520), RepeatMode.Reverse), label = "e2")
    val s3 = tr?.animateFloat(0.4f, 0.95f, infiniteRepeatable(tween(380), RepeatMode.Reverse), label = "e3")
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(G.Surface).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.size(56.dp).clip(RoundedCornerShape(16.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF3A2A5C), Color(0xFF1B3A4A)))),
                contentAlignment = Alignment.Center
            ) {
                Canvas(Modifier.size(26.dp, 22.dp)) {
                    val e1 = s1?.value ?: 0.6f; val e2 = s2?.value ?: 0.9f; val e3 = s3?.value ?: 0.45f
                    listOf(e1, e2, e3, (e1 + e2) / 2).forEachIndexed { i, h ->
                        val x = 3f + i * (size.width / 4f)
                        drawLine(G.Mint, Offset(x, size.height), Offset(x, size.height * (1f - h)), strokeWidth = 4.dp.toPx() * 0.9f, cap = StrokeCap.Round)
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                Text(card["title"].orEmpty(), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = G.Text, maxLines = 1)
                Text(listOf(card["artist"].orEmpty(), card["app"].orEmpty()).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 13.sp, color = G.TextMuted, maxLines = 1)
            }
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(G.Mint).clickable(onClickLabel = "Duraklat", role = Role.Button, onClick = onPause),
                contentAlignment = Alignment.Center
            ) { Icon(painterResource(R.drawable.ic_pause), "Duraklat", tint = G.Bg, modifier = Modifier.size(18.dp)) }
        }
        SourceLabel(source)
    }
}

/** "Hangisi?" kartı: aynı ada uyan kişiler; dokun ya da "ikincisi" de */
@Composable
fun ChoiceCard(text: String, options: List<String>, live: Boolean, source: String, onPick: (String) -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(G.Surface).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(if (live) "Hangisi?" else text, fontSize = if (live) 17.sp else 15.sp, fontWeight = FontWeight.SemiBold, color = G.Text)
        if (live) options.forEachIndexed { i, name ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(G.SurfaceHigh)
                    .clickable(role = Role.Button, onClickLabel = name) { onPick(name) }.padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(Modifier.size(30.dp).clip(CircleShape).background(G.LilacBg), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = G.Lilac)
                }
                Text(name, Modifier.weight(1f), fontSize = 16.sp, color = G.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (live) Text("Dokun ya da \"ikincisi\" de", fontSize = 12.sp, color = G.TextMuted)
        SourceLabel(source)
    }
}

/** Onay kartı: 30 sn geri sayan halka, Gönder / İptal */
@Composable
fun ConfirmCard(question: String, onYes: () -> Unit, onNo: () -> Unit) {
    val prog = remember(question) { Animatable(1f) }
    LaunchedEffect(question) { prog.animateTo(0f, tween(30_000, easing = LinearEasing)) }
    val secs = (prog.value * 30).toInt().coerceAtLeast(0)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(G.ConfirmBg)
            .border(BorderStroke(1.dp, G.ConfirmBorder), RoundedCornerShape(28.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            IconTile(R.drawable.ic_send, Color(0xFF4ADE80), Color(0xFF183A2A), 40.dp, 20.dp)
            Text("ONAY BEKLİYOR", Modifier.weight(1f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, color = G.Lilac)
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(40.dp)) {
                    val sw = 3.dp.toPx()
                    drawArc(Color(0xFF2E2C4A), 0f, 360f, false, style = Stroke(sw))
                    drawArc(G.Lilac, -90f, 360f * prog.value, false, style = Stroke(sw, cap = StrokeCap.Round))
                }
                Text("$secs", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = G.Text)
            }
        }
        Text(question, fontSize = 16.sp, lineHeight = 22.sp, color = G.Text,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0xFF16152A)).padding(horizontal = 14.dp, vertical = 12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Evet, yap", textAlign = TextAlign.Center, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1A1033),
                modifier = Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(24.dp)).background(G.Lilac)
                    .clickable(role = Role.Button, onClick = onYes).padding(top = 13.dp))
            Text("İptal", textAlign = TextAlign.Center, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = G.Text,
                modifier = Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(24.dp)).border(1.dp, Color(0xFF4A4670), RoundedCornerShape(24.dp))
                    .clickable(role = Role.Button, onClick = onNo).padding(top = 13.dp))
        }
    }
}

@Composable
fun Banner(text: String, tint: Color = G.Amber, bg: Color = G.AmberBg, action: String? = null, onAction: () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(bg).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text, Modifier.weight(1f), fontSize = 13.sp, color = tint)
        if (action != null) {
            Spacer(Modifier.width(8.dp))
            Text(action, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = G.Text,
                modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onAction).padding(8.dp))
        }
    }
}

/** Ayar/hafıza bölümü kartı */
@Composable
fun SectionCard(@DrawableRes icon: Int, tint: Color, bg: Color, title: String, trailing: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(G.Surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            IconTile(icon, tint, bg)
            Text(title, Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = G.Text)
            trailing()
        }
        content()
    }
}

@Composable
fun Tag(text: String, fg: Color, bg: Color) {
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = fg,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 10.dp, vertical = 4.dp))
}

/** Seçmeli segment (Kaydetme / 1 hafta / 1 ay, hafıza sekmeleri) */
@Composable
fun Segmented(options: List<String>, selected: Int, accent: Color, onAccent: Color, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(G.SurfaceHigh).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEachIndexed { i, o ->
            val sel = i == selected
            Text(o, textAlign = TextAlign.Center, fontSize = 13.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                color = if (sel) onAccent else G.TextSoft,
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(if (sel) accent else Color.Transparent)
                    .clickable(role = Role.Tab, onClick = { onSelect(i) }).padding(vertical = 10.dp))
        }
    }
}

/** Basılınca hafif küçülen düğme davranışı için yardımcı */
fun Modifier.pressScale(pressed: Boolean): Modifier = this.scale(if (pressed) 0.95f else 1f)

/** "Neler yapabilirsin?" kartı: yetenek grupları ve örnek cümleler; örneğe dokununca o komut gönderilir */
@Composable
fun HelpCard(onTry: (String) -> Unit) {
    val style = mapOf(
        "phone" to Triple(R.drawable.ic_chat, G.Lilac, G.LilacBg),
        "music" to Triple(R.drawable.ic_music, G.Mint, G.MintBg),
        "time" to Triple(R.drawable.ic_bell, G.Blue, G.BlueBg),
        "lists" to Triple(R.drawable.ic_calendar, G.Amber, G.AmberBg),
        "info" to Triple(R.drawable.ic_cloud, G.Blue, G.BlueBg),
        "device" to Triple(R.drawable.ic_settings, G.TextSoft, G.SurfaceHigh),
        "memory" to Triple(R.drawable.ic_memory, G.Rose, G.RoseBg),
        "chat" to Triple(R.drawable.ic_spark, G.Lilac, G.LilacBg),
    )
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(G.Surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Neler yapabilirim", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = G.Text)
        com.furkan.asistan.nlu.Capabilities.GROUPS.forEach { g ->
            val (icon, tint, bg) = style[g.key] ?: Triple(R.drawable.ic_spark, G.Blue, G.BlueBg)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconTile(icon, tint, bg, 36.dp, 18.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(g.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = G.Text)
                    g.examples.forEach { ex ->
                        val tryable = !ex.contains("…") && !ex.contains("/")
                        Text("“$ex”", fontSize = 13.sp, color = if (tryable) G.TextSoft else G.TextMuted,
                            modifier = if (tryable) Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { onTry(ex) }.padding(vertical = 2.dp) else Modifier.padding(vertical = 2.dp))
                    }
                }
            }
        }
        Text("Bir örneğe dokunursan hemen denerim.", fontSize = 12.sp, color = G.TextFaint)
    }
}
