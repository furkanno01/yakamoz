package com.furkan.asistan.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.Dp
import com.furkan.asistan.ui.theme.G
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class OrbMode { Idle, Listening, Thinking, Speaking }

/**
 * Işık küresi: içinde mavi/mor/nane renk kümeleri sıvı gibi akar; dinlerken ortadan geçen dalga
 * mikrofon seviyesine göre büyür, konuşurken ritimli dalgalanır, beklerken nefes alır.
 */
@Composable
fun Orb(mode: OrbMode, level: () -> Float, size: Dp, modifier: Modifier = Modifier, glow: Boolean = true) {
    // Zaman yalnızca çizimde okunur (yeniden oluşturma yok). Beklerken saniyede ~30 kare yeter: ana ekran boşta pil yakmasın.
    val time = remember { mutableLongStateOf(0L) }
    val lvState = remember { mutableFloatStateOf(0f) }
    val current by rememberUpdatedState(mode)
    LaunchedEffect(Unit) {
        val t0 = withFrameNanos { it }
        var last = 0L
        while (true) withFrameNanos { now ->
            if (current != OrbMode.Idle || now - last >= 30_000_000L) {
                last = now
                val target = if (current == OrbMode.Listening) level() else 0f
                lvState.floatValue += (target - lvState.floatValue) * 0.18f
                time.longValue = now - t0
            }
        }
    }
    val base by animateFloatAsState(
        when (mode) { OrbMode.Idle -> 0.15f; OrbMode.Thinking -> 0.35f; OrbMode.Speaking -> 0.8f; OrbMode.Listening -> 0.45f },
        tween(500), label = "ws"
    )
    val clip = remember { Path() }
    val wavePath = remember { Path() }

    Canvas(modifier.size(size)) {
        val sec = time.longValue / 1e9f
        val full = (2 * PI).toFloat()
        // Çarpanlar tam sayı olmadığından açılar sarılmadan akar; döngü sonunda sıçrama olmaz
        val t = sec / 9f * full
        val phase = sec / 1.5f * full
        val breathe = 1f + 0.04f * sin(sec / 5.2f * full)
        val lv = lvState.floatValue
        val waveStrength = base + lv
        val c = center
        val scale = if (mode == OrbMode.Idle) breathe else 1f + lv * 0.07f
        val r = this.size.minDimension / 2f * 0.70f * scale
        if (glow) drawCircle(
            Brush.radialGradient(listOf(G.Blue.copy(alpha = 0.42f + lv * 0.2f), G.Violet.copy(alpha = 0.12f), Color.Transparent), c, r * 1.42f),
            r * 1.42f, c
        )
        clip.rewind(); clip.addOval(Rect(c, r))
        clipPath(clip) {
            drawCircle(G.OrbDeep, r, c)
            blob(G.Blue, c, t, r * 0.34f, r * 0.98f)
            blob(G.Violet, c, t * 1.3f + 2.1f, r * 0.42f, r * 0.92f)
            blob(G.Mint, c, -t * 0.8f + 4f, r * 0.46f, r * 0.72f)
            blob(G.BlueLight, c, t * 0.6f + 1f, r * 0.2f, r * 0.5f)
            // dalgalar
            val speakPulse = if (mode == OrbMode.Speaking) 0.65f + 0.35f * sin(t * 6f) else 1f
            val amp = r * 0.32f * waveStrength * speakPulse
            wave(wavePath, c, r, amp, phase, 1f, Color.White.copy(alpha = 0.9f), r * 0.035f)
            wave(wavePath, c, r, amp * 0.6f, phase * 1.35f + 1.2f, -1f, Color.White.copy(alpha = 0.4f), r * 0.024f)
            // cam yansıması
            drawCircle(
                Brush.radialGradient(listOf(Color.White.copy(alpha = 0.5f), Color.Transparent), c + Offset(-r * 0.36f, -r * 0.48f), r * 0.75f),
                r, c
            )
        }
    }
}

private fun DrawScope.blob(color: Color, c: Offset, ang: Float, dist: Float, rad: Float) {
    val p = c + Offset(cos(ang) * dist, sin(ang) * dist)
    drawCircle(Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), p, rad), rad, p, blendMode = BlendMode.Screen)
}

private fun DrawScope.wave(path: Path, c: Offset, r: Float, amp: Float, phase: Float, dir: Float, color: Color, width: Float) {
    path.rewind()
    val steps = 64
    for (i in 0..steps) {
        val f = i / steps.toFloat()
        val x = c.x - r + 2 * r * f
        val env = sin(f * PI.toFloat()) // uçlarda incelir
        val y = c.y + dir * amp * env * sin(f * 4f * PI.toFloat() + phase)
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    drawPath(path, color, style = Stroke(width = width, cap = StrokeCap.Round))
}
