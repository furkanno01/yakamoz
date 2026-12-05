package com.furkan.asistan.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.furkan.asistan.R
import com.furkan.asistan.memory.MemoryStore
import com.furkan.asistan.ui.components.IconTile
import com.furkan.asistan.ui.components.Segmented
import com.furkan.asistan.ui.theme.G

private data class MemItem(val title: String, val sub: String, val remove: () -> Unit)

@Composable
fun MemoryScreen(onBack: () -> Unit) {
    val appCtx = LocalContext.current.applicationContext
    val mem = remember { MemoryStore(appCtx) }
    var tick by remember { mutableIntStateOf(0) }
    var tab by remember { mutableIntStateOf(0) }

    val facts = remember(tick) { mem.facts().map { MemItem(it, "Bilgi", { mem.removeFact(it) }) } }
    val people = remember(tick) { mem.aliases().map { (a, n) -> MemItem(a.replaceFirstChar { c -> c.titlecase() }, "Rehberde: $n", { mem.removeAlias(a) }) } }
    val places = remember(tick) { mem.places().map { (p, addr) -> MemItem(p.replaceFirstChar { c -> c.titlecase() }, addr, { mem.removePlace(p) }) } }
    val routines = remember(tick) { mem.routines().map { (t, steps) -> MemItem("\"$t\"", steps.joinToString(" · "), { mem.removeRoutine(t) }) } }

    data class TabDef(val name: String, @DrawableRes val icon: Int, val tint: Color, val bg: Color, val items: List<MemItem>, val empty: String)
    val tabs = listOf(
        TabDef("Bilgiler", R.drawable.ic_spark, G.Lilac, G.LilacBg, facts, "\"Bunu hatırla: kızımın doğum günü 12 Mart\" de"),
        TabDef("Kişiler", R.drawable.ic_person, G.Blue, G.BlueBg, people, "\"Annem rehberdeki Ayşe Yılmaz\" de"),
        TabDef("Yerler", R.drawable.ic_place, G.Mint, G.MintBg, places, "\"Evim Bursa Nilüfer şu adres\" de"),
        TabDef("Rutinler", R.drawable.ic_routine, G.Amber, G.AmberBg, routines, "\"İyi geceler dediğimde alarmı 7'ye kur\" de"),
    )

    Column(Modifier.fillMaxSize().background(G.Bg).statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader("Hafıza", onBack)
        Text("Yakamoz'un senin hakkında bildikleri. Sesle eklenir, buradan silinir. Yalnızca soruyla ilgili olanlar yapay zekâya gönderilir.",
            fontSize = 13.sp, lineHeight = 18.sp, color = G.TextMuted, modifier = Modifier.padding(horizontal = 20.dp))
        Box(Modifier.padding(16.dp)) {
            Segmented(tabs.map { "${it.name} ${it.items.size}" }, tab, G.Blue, G.Bg) { tab = it }
        }
        AnimatedContent(tab, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "tab") { t ->
            val d = tabs[t]
            if (d.items.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    IconTile(d.icon, d.tint, d.bg, 64.dp, 30.dp)
                    Text("Henüz kayıt yok", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = G.Text)
                    Text(d.empty, fontSize = 14.sp, color = G.TextMuted)
                }
            } else LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(d.items, key = { it.title + it.sub }) { m ->
                    Row(
                        Modifier.fillMaxWidth().animateItem().clip(RoundedCornerShape(22.dp)).background(G.Surface).padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconTile(d.icon, d.tint, d.bg, 40.dp, 20.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(m.title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = G.Text)
                            Text(m.sub, fontSize = 12.sp, color = G.TextMuted, maxLines = 2)
                        }
                        Box(
                            Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(G.SurfaceHigh)
                                .clickable(onClickLabel = "Sil", role = Role.Button) { m.remove(); tick++ },
                            contentAlignment = Alignment.Center
                        ) { Icon(painterResource(R.drawable.ic_trash), "Sil", tint = G.Rose, modifier = Modifier.size(18.dp)) }
                    }
                }
            }
        }
    }
}
