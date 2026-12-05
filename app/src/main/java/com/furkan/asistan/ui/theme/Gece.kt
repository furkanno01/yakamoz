package com.furkan.asistan.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** "Gece Işığı" teması: derin gece zemini, aurora vurguları (Material 3 Expressive ton mantığıyla). */
object G {
    val Bg = Color(0xFF0B0C12)
    val Surface = Color(0xFF161824)
    val SurfaceHigh = Color(0xFF1F2232)
    val SurfaceHigher = Color(0xFF2A2D3E)
    val Text = Color(0xFFECEEF7)
    val TextSoft = Color(0xFFC9CCDB)
    val TextMuted = Color(0xFF8E93A8)
    val TextFaint = Color(0xFF6E7389)
    val Blue = Color(0xFF8AB4FF)
    val BlueLight = Color(0xFFC4D7FF)
    val Violet = Color(0xFF9B7BFF)
    val Lilac = Color(0xFFC9A7FF)
    val Mint = Color(0xFF6EE7C8)
    val Amber = Color(0xFFFFD27A)
    val Rose = Color(0xFFFF9BB8)
    val OrbDeep = Color(0xFF241F4E)
    val UserBubble = Color(0xFF2B3A66)
    val ConfirmBg = Color(0xFF22213A)
    val ConfirmBorder = Color(0xFF3B3766)
    val Outline = Color(0xFF343850)

    // ikon zeminleri (tonal)
    val AmberBg = Color(0xFF2B2614)
    val MintBg = Color(0xFF13281F)
    val BlueBg = Color(0xFF1A2238)
    val LilacBg = Color(0xFF251A38)
    val RoseBg = Color(0xFF2B1A22)
}

private val scheme = darkColorScheme(
    primary = G.Blue, onPrimary = Color(0xFF0B1430),
    primaryContainer = G.BlueBg, onPrimaryContainer = G.BlueLight,
    secondary = G.Mint, onSecondary = Color(0xFF0B2A20),
    tertiary = G.Lilac, onTertiary = Color(0xFF1A1033),
    tertiaryContainer = G.ConfirmBg, onTertiaryContainer = G.Text,
    background = G.Bg, onBackground = G.Text,
    surface = G.Bg, onSurface = G.Text,
    surfaceVariant = G.Surface, onSurfaceVariant = G.TextMuted,
    surfaceContainer = G.Surface, surfaceContainerHigh = G.SurfaceHigh, surfaceContainerHighest = G.SurfaceHigher,
    outline = G.Outline, outlineVariant = Color(0xFF262A3A),
)

@Composable
fun GeceTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, content = content)
