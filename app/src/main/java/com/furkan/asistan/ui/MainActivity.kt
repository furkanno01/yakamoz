package com.furkan.asistan.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.furkan.asistan.AppContainer
import com.furkan.asistan.R
import com.furkan.asistan.conversation.ChatMessage
import com.furkan.asistan.conversation.Phase
import com.furkan.asistan.service.AssistantService
import com.furkan.asistan.ui.components.Banner
import com.furkan.asistan.ui.components.ChoiceCard
import com.furkan.asistan.ui.components.ConfirmCard
import com.furkan.asistan.ui.components.IconChip
import com.furkan.asistan.ui.components.HelpCard
import com.furkan.asistan.ui.components.Examples
import com.furkan.asistan.ui.components.MusicCard
import com.furkan.asistan.ui.components.Orb
import com.furkan.asistan.ui.components.OrbMode
import com.furkan.asistan.ui.components.ReplyCard
import com.furkan.asistan.ui.components.StatusChip
import com.furkan.asistan.ui.components.SuggestionCard
import com.furkan.asistan.ui.components.UserBubble
import com.furkan.asistan.ui.components.WeatherCard
import com.furkan.asistan.ui.components.graphicsRise
import com.furkan.asistan.ui.theme.G
import com.furkan.asistan.ui.theme.GeceTheme
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val vm: AssistantViewModel by viewModels()

    override fun onResume() {
        super.onResume()
        // Servis sistem tarafından kapatıldıysa uygulama ön plandayken yeniden başlat (Android 14+ kuralı)
        if (AppContainer.settings.wakeEnabled) runCatching { AssistantService.start(this) }
        vm.onAppForeground()
    }

    override fun onStart() { super.onStart(); FloatingOrb.visible.value = true }

    override fun onStop() {
        super.onStop()
        FloatingOrb.visible.value = false
        vm.onAppBackground()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Uygulama hep koyu: durum çubuğu simgeleri telefon açık temadayken de beyaz olsun
        val bar = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bar, bar)
        AppContainer.init(this)
        setContent { GeceTheme { AppRoot(vm) } }
        if (savedInstanceState == null) handleLaunch(intent, fresh = true)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunch(intent, fresh = false)
    }

    /** Yan tuş / kulaklık tuşu / kısayol / hızlı ayarlar düğmesi (yalnızca eylem adına bakılır). */
    private fun handleLaunch(intent: android.content.Intent?, fresh: Boolean) {
        when (com.furkan.asistan.launch.LaunchActions.classify(intent?.action, fresh)) {
            com.furkan.asistan.launch.LaunchActions.Kind.LISTEN -> window.decorView.postDelayed({ vm.listenNow() }, 300)
            com.furkan.asistan.launch.LaunchActions.Kind.ALARMS -> vm.openAlarms.value = true
            com.furkan.asistan.launch.LaunchActions.Kind.TOGGLE_WAKE -> vm.toggleWake()
            com.furkan.asistan.launch.LaunchActions.Kind.ENABLE_WAKE -> vm.enableWake()
            com.furkan.asistan.launch.LaunchActions.Kind.NORMAL_OPEN -> if (vm.listenOnOpen) window.decorView.postDelayed({ vm.listenNow() }, 300)
            com.furkan.asistan.launch.LaunchActions.Kind.NONE -> {}
        }
    }
}

internal val RUNTIME_PERMISSIONS = arrayOf(
    Manifest.permission.RECORD_AUDIO,
    Manifest.permission.POST_NOTIFICATIONS,
    Manifest.permission.READ_CONTACTS,
    Manifest.permission.CALL_PHONE,
    Manifest.permission.READ_CALENDAR,
    Manifest.permission.WRITE_CALENDAR,
)

enum class Screen { Home, Settings, Memory, Alarms }

@Composable
fun AppRoot(vm: AssistantViewModel) {
    var screen by remember { mutableStateOf(Screen.Home) }
    val openAlarms by vm.openAlarms.collectAsState()
    LaunchedEffect(openAlarms) { if (openAlarms) { screen = Screen.Alarms; vm.openAlarms.value = false } }
    BackHandler(enabled = screen != Screen.Home) { screen = Screen.Home }
    Box(Modifier.fillMaxSize().background(G.Bg)) {
        AnimatedContent(
            targetState = screen,
            transitionSpec = {
                if (targetState != Screen.Home) (slideInHorizontally(tween(380)) { it / 3 } + fadeIn(tween(300))) togetherWith fadeOut(tween(200))
                else fadeIn(tween(300)) togetherWith (slideOutHorizontally(tween(320)) { it / 3 } + fadeOut(tween(250)))
            },
            label = "screen"
        ) { s ->
            when (s) {
                Screen.Home -> HomeScreen(vm, onSettings = { screen = Screen.Settings }, onMemory = { screen = Screen.Memory }, onAlarms = { screen = Screen.Alarms })
                Screen.Settings -> SettingsScreen(vm, onBack = { screen = Screen.Home })
                Screen.Memory -> MemoryScreen(onBack = { screen = Screen.Home })
                Screen.Alarms -> AlarmsScreen(onBack = { screen = Screen.Home })
            }
        }
    }
}

private fun greeting(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
    in 5..11 -> "Günaydın"
    in 12..16 -> "İyi günler"
    in 17..21 -> "İyi akşamlar"
    else -> "İyi geceler"
}

@Composable
fun HomeScreen(vm: AssistantViewModel, onSettings: () -> Unit, onMemory: () -> Unit, onAlarms: () -> Unit) {
    val state by vm.state.collectAsState()
    val ctx = LocalContext.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    var typed by remember { mutableStateOf("") }
    var permissionNote by remember { mutableStateOf<String?>(null) }
    var permanentlyDenied by remember { mutableStateOf(false) }
    var listenAfterGrant by remember { mutableStateOf(false) }

    fun missing() = RUNTIME_PERMISSIONS.filter { ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val micOk = result[Manifest.permission.RECORD_AUDIO] ?: missing().none { it == Manifest.permission.RECORD_AUDIO }
        permissionNote = when {
            !micOk -> "Mikrofon izni yok: yazarak komut verebilirsin."
            missing().isNotEmpty() -> "Bazı izinler verilmedi; ilgili özellikler çalışmaz."
            else -> null
        }
        val act = ctx as? android.app.Activity
        permanentlyDenied = act != null && result.any { (perm, ok) -> !ok && !act.shouldShowRequestPermissionRationale(perm) }
        if (micOk && listenAfterGrant) vm.onMicClick()
        listenAfterGrant = false
    }
    LaunchedEffect(Unit) { if (missing().isNotEmpty()) launcher.launch(missing().toTypedArray()) }

    fun mic() {
        focusManager.clearFocus(force = true); keyboard?.hide()
        if (missing().contains(Manifest.permission.RECORD_AUDIO)) { listenAfterGrant = true; launcher.launch(RUNTIME_PERMISSIONS) }
        else vm.onMicClick()
    }
    fun send() {
        if (typed.isNotBlank()) { vm.submitText(typed); typed = "" }
        else if (state.hasImage) vm.submitText("Bu fotoğrafta ne var?")
    }

    // Kamerayla sor
    val photoUri = remember {
        val f = java.io.File(ctx.cacheDir, "kamera/foto.jpg").apply { parentFile?.mkdirs() }
        androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) vm.onPhotoTaken(photoUri) }
    val thumb by vm.photoThumb.collectAsState()

    val level = remember { { vm.level.value } }
    val listening = state.phase == Phase.LISTENING
    // Dinleme ekranı açılınca klavye kapansın (yazı kutusu odakta kalıyordu)
    LaunchedEffect(listening) { if (listening) { focusManager.clearFocus(force = true); keyboard?.hide() } }
    val showChat by vm.showChat.collectAsState()
    // Açılışta ana ekran; konuşma başlayınca (dinleme/düşünme) sohbete geç
    LaunchedEffect(state.phase) { if (state.phase != Phase.IDLE) vm.showChat.value = true }
    val chatMode = showChat
    BackHandler(enabled = chatMode && state.phase == Phase.IDLE) { vm.showChat.value = false }

    Box(Modifier.fillMaxSize().background(G.Bg)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            // Üst çubuk
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (chatMode) {
                    IconChip(R.drawable.ic_back, "Ana ekran", { vm.showChat.value = false })
                    Spacer(Modifier.size(10.dp))
                    Orb(orbMode(state.phase), level, 40.dp, glow = false)
                    Column(Modifier.padding(start = 8.dp).weight(1f)) {
                        Text("Yakamoz", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = G.Text)
                        Text(phaseText(state.phase), fontSize = 12.sp, color = G.Mint)
                    }
                    IconChip(R.drawable.ic_trash, "Sohbeti temizle", { vm.clearChat() })
                    Spacer(Modifier.size(8.dp))
                } else {
                    StatusChip(if (state.s.wakeEnabled) "\"${state.s.wakePhrase.replaceFirstChar { it.titlecase() }}\" dinliyor" else "Uyandırma kapalı", state.s.wakeEnabled)
                    Spacer(Modifier.weight(1f))
                    if (state.messages.isNotEmpty()) {
                        IconChip(R.drawable.ic_chat, "Konuşma geçmişi", { vm.showChat.value = true })
                        Spacer(Modifier.size(8.dp))
                    }
                }
                IconChip(R.drawable.ic_memory, "Hafıza", onMemory)
                Spacer(Modifier.size(8.dp))
                IconChip(R.drawable.ic_settings, "Ayarlar", onSettings)
            }

            // Uyarılar
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                state.s.lowStorageMb?.let { Banner("Telefonda $it MB boş alan kaldı; uygulama kararsız çalışabilir.") }
                if (state.s.apiKeyMasked == "girilmedi" && state.s.groqKeyMasked == "girilmedi" && state.s.claudeKeyMasked == "girilmedi")
                    Banner("Yapay zekâ anahtarı yok: sadece temel komutlar çalışır.", action = "Ayarlar", onAction = onSettings)
                if (state.s.accessibilityLost) Banner("Erişilebilirlik izni kapanmış: Spotify'da şarkı açma ve WhatsApp'ta ilk mesaj çalışmaz.", action = "Aç", onAction = {
                    runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    vm.dismissAccessibilityWarning()
                })
                permissionNote?.let { note ->
                    if (permanentlyDenied && missing().isNotEmpty()) Banner(note, action = "İzin ver", onAction = {
                        ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            .setData(android.net.Uri.fromParts("package", ctx.packageName, null)))
                    }) else Banner(note)
                }
            }

            if (!chatMode) {
                HomeIdle(Modifier.weight(1f), level, state.s.userName, if (state.s.wakeEnabled) state.s.wakePhrase else "",
                    onRoutine = { vm.submitText("günaydın") },
                    onMusic = { vm.submitText("spotify müzik başlat") },
                    onListen = { mic() }, onHelp = { vm.submitText("neler yapabilirsin") }, onAlarms = onAlarms)
            } else {
                ChatList(state.messages, Modifier.weight(1f), onPause = { vm.submitText("durdur") }, onTry = { vm.submitText(it) }, onAlarms = onAlarms)
            }

            AnimatedVisibility(state.pendingQuestion != null, enter = fadeIn() + scaleIn(initialScale = 0.96f), exit = fadeOut() + scaleOut(targetScale = 0.96f)) {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    ConfirmCard(state.pendingQuestion.orEmpty(), onYes = { vm.answerConfirmation(true) }, onNo = { vm.answerConfirmation(false) })
                }
            }

            AnimatedVisibility(state.hasImage && thumb != null) {
                Row(
                    Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(G.Surface).padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    thumb?.let { androidx.compose.foundation.Image(it.asImageBitmap(), null, Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)),
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop) }
                    Column(Modifier.weight(1f)) {
                        Text("Fotoğraf eklendi", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = G.Text)
                        Text("Şimdi sor: yaz ya da mikrofona bas", fontSize = 12.sp, color = G.TextMuted)
                    }
                    IconChip(R.drawable.ic_close, "Fotoğrafı kaldır", { vm.clearPhoto() }, 40.dp)
                }
            }

            InputBar(typed, { typed = it }, ::send, ::mic, state.sessionActive, state.hasImage, onCamera = { camera.launch(photoUri) })
        }

        // Dinleme ekranı (tam ekran)
        AnimatedVisibility(listening, enter = fadeIn(tween(250)), exit = fadeOut(tween(250))) {
            ListeningOverlay(state.partial, level, onStop = { vm.onMicClick() })
        }
    }
}

private fun orbMode(p: Phase) = when (p) {
    Phase.LISTENING -> OrbMode.Listening
    Phase.THINKING -> OrbMode.Thinking
    Phase.SPEAKING -> OrbMode.Speaking
    Phase.IDLE -> OrbMode.Idle
}

private fun phaseText(p: Phase) = when (p) {
    Phase.LISTENING -> "Dinliyor…"
    Phase.THINKING -> "Düşünüyor…"
    Phase.SPEAKING -> "Konuşuyor…"
    Phase.IDLE -> "Hazır"
}

@Composable
private fun HomeIdle(modifier: Modifier, level: () -> Float, name: String, wakePhrase: String, onRoutine: () -> Unit, onMusic: () -> Unit, onListen: () -> Unit, onHelp: () -> Unit, onAlarms: () -> Unit) {
    val rise = remember { Animatable(0f) }
    LaunchedEffect(Unit) { rise.animateTo(1f, tween(700, easing = FastOutSlowInEasing)) }
    val date = remember { SimpleDateFormat("EEEE, d MMMM", Locale.forLanguageTag("tr-TR")).format(Date()).replaceFirstChar { it.titlecase() } }
    Column(modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(date, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = G.TextMuted)
                NextAlarmChip(onAlarms)
            }
            Text(if (name.isBlank()) greeting() else "${greeting()},\n$name", fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.Bold, color = G.Text,
                modifier = Modifier.padding(top = 6.dp).graphicsRise(rise.value))
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Konuş", onClick = onListen),
            contentAlignment = Alignment.Center
        ) {
            Orb(OrbMode.Idle, level, 230.dp)
            Text(if (wakePhrase.isBlank()) "Konuşmak için dokun" else "Dokun ya da \"${wakePhrase.replaceFirstChar { it.titlecase() }}\" de", fontSize = 13.sp, color = G.TextMuted, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp))
        }
        Text("ÖNERİLER", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp, color = G.TextFaint, modifier = Modifier.padding(start = 20.dp, bottom = 10.dp))
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SuggestionCard(R.drawable.ic_sun, G.Amber, G.AmberBg, "Günaydın rutini", Examples.ROUTINE, 120, Modifier.weight(1f), onRoutine)
                SuggestionCard(R.drawable.ic_music, G.Mint, G.MintBg, "Müzik çal", Examples.MUSIC, 200, Modifier.weight(1f), onMusic)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SuggestionCard(R.drawable.ic_bell, G.Blue, G.BlueBg, "Hatırla & planla", Examples.REMIND, 280, Modifier.weight(1f), onListen)
                SuggestionCard(R.drawable.ic_spark, G.Lilac, G.LilacBg, "Neler yapabilirim?", Examples.DISCOVER, 360, Modifier.weight(1f), onHelp)
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun ChatList(messages: List<ChatMessage>, modifier: Modifier, onPause: () -> Unit, onTry: (String) -> Unit, onAlarms: () -> Unit) {
    val listState = rememberLazyListState()
    val lastId = messages.lastOrNull()?.id
    LaunchedEffect(lastId) { if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1) }
    LazyColumn(modifier.fillMaxWidth(), state = listState, verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        items(messages, key = { it.id }) { m ->
            Box(Modifier.animateItem()) {
                when {
                    m.fromUser -> UserBubble(m.text)
                    m.card?.get("type") == "weather" -> WeatherCard(m.card, m.source)
                    m.card?.get("type") == "music" -> MusicCard(m.card, m.source, live = m.id == lastId, onPause)
                    m.card?.get("type") == "choice" -> ChoiceCard(m.text, m.card["options"].orEmpty().split("\n"), live = m.id == lastId, m.source, onTry)
                    m.card?.get("type") == "alarms" -> AlarmSummaryCard(m.text, m.source, onAlarms)
                    m.card?.get("type") == "help" -> HelpCard(onTry)
                    else -> ReplyCard(m.text, m.source, m.source == "hata")
                }
            }
        }
    }
}

@Composable
private fun InputBar(value: String, onChange: (String) -> Unit, onSend: () -> Unit, onMic: () -> Unit, active: Boolean, hasImage: Boolean, onCamera: () -> Unit) {
    val typing = value.isNotBlank() && !active
    val label = when { typing -> "Gönder"; active -> "Durdur"; else -> "Konuş" }
    val icon = when { typing -> R.drawable.ic_send; active -> R.drawable.ic_stop; else -> R.drawable.ic_mic }
    val tr = rememberInfiniteTransition(label = "glow")
    val g = tr.animateFloat(0.35f, 1f, infiniteRepeatable(tween(1600), RepeatMode.Reverse), label = "g")
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(28.dp)).background(G.Surface).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                if (value.isEmpty()) Text("Yaz ya da konuş…", fontSize = 16.sp, color = G.TextMuted)
                BasicTextField(
                    value = value, onValueChange = onChange, singleLine = true,
                    textStyle = TextStyle(color = G.Text, fontSize = 16.sp), cursorBrush = SolidColor(G.Blue),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSend() }),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (value.isEmpty()) Icon(painterResource(R.drawable.ic_camera), "Fotoğrafla sor", tint = if (hasImage) G.Mint else G.TextMuted,
                modifier = Modifier.size(34.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClickLabel = "Fotoğrafla sor", onClick = onCamera).padding(5.dp))
        }
        Box(
            Modifier.size(72.dp)
                // Parıltı yalnızca çizimde değişir; eskiden her karede bütün giriş çubuğu yeniden oluşturuluyordu
                .drawBehind {
                    drawCircle(Brush.radialGradient(listOf(G.Violet.copy(alpha = 0.55f * g.value), Color.Transparent), radius = size.minDimension * 0.82f), size.minDimension * 0.82f)
                }
                .clip(RoundedCornerShape(26.dp))
                .background(
                    when {
                        typing -> Brush.linearGradient(listOf(G.Mint, G.Blue))
                        active -> Brush.linearGradient(listOf(G.Rose, G.Violet))
                        else -> Brush.linearGradient(listOf(G.Blue, G.Violet))
                    }
                )
                .clickable(onClickLabel = label, role = Role.Button, onClick = if (typing) onSend else onMic),
            contentAlignment = Alignment.Center
        ) {
            // Yazı varken büyük düğme "Gönder" olur (yanlışlıkla mikrofona basılmasın)
            AnimatedContent(targetState = icon, transitionSpec = {
                (scaleIn(initialScale = 0.6f) + fadeIn()) togetherWith (scaleOut(targetScale = 0.6f) + fadeOut())
            }, label = "btn") { ic -> Icon(painterResource(ic), label, tint = G.Bg, modifier = Modifier.size(30.dp)) }
        }
    }
}

@Composable
private fun ListeningOverlay(partial: String, level: () -> Float, onStop: () -> Unit) {
    Box(
        Modifier.fillMaxSize()
            .background(Brush.radialGradient(listOf(Color(0xFF1B1A3A), G.Bg), radius = 1400f))
            .clickable(enabled = false) {}
            .statusBarsPadding().navigationBarsPadding()
    ) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.weight(1f))
            Orb(OrbMode.Listening, level, 300.dp)
            Spacer(Modifier.height(24.dp))
            Text("DİNLİYORUM", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp, color = G.Blue)
            Spacer(Modifier.height(12.dp))
            Text(partial.ifBlank { "Seni dinliyorum…" }, fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold,
                color = if (partial.isBlank()) G.TextFaint else G.Text, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 32.dp))
            Spacer(Modifier.weight(1f))
            Text("\"tamam\" de, kapansın", fontSize = 13.sp, color = G.TextSoft,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.06f)).padding(horizontal = 14.dp, vertical = 8.dp))
            Spacer(Modifier.height(18.dp))
            Box(
                Modifier.size(76.dp).clip(RoundedCornerShape(50)).background(G.Text)
                    .clickable(onClickLabel = "Dinlemeyi bitir", role = Role.Button, onClick = onStop),
                contentAlignment = Alignment.Center
            ) { Icon(painterResource(R.drawable.ic_stop), "Dinlemeyi bitir", tint = G.Bg, modifier = Modifier.size(26.dp)) }
            Spacer(Modifier.height(32.dp))
        }
    }
}
