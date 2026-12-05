package com.furkan.asistan.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
fun Orb(mode: OrbMode, level: Float, size: Dp, modifier: Modifier = Modifier, glow: Boolean = true) {
    val tr = rememberInfiniteTransition(label = "orb")
    val t by tr.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(9000, easing = LinearEasing)), label = "t")
    val phase by tr.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(1500, easing = LinearEasing)), label = "p")
    val breathe by tr.animateFloat(0.96f, 1.04f, infiniteRepeatable(tween(2600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "b")
    val lv by animateFloatAsState(if (mode == OrbMode.Listening) level else 0f, spring(stiffness = Spring.StiffnessMediumLow), label = "lv")
    val waveStrength by animateFloatAsState(
        when (mode) { OrbMode.Idle -> 0.15f; OrbMode.Thinking -> 0.35f; OrbMode.Speaking -> 0.8f; OrbMode.Listening -> 0.45f + lv },
        tween(500), label = "ws"
    )

    Canvas(modifier.size(size)) {
        val c = center
        val scale = if (mode == OrbMode.Idle) breathe else 1f + lv * 0.07f
        val r = this.size.minDimension / 2f * 0.70f * scale
        if (glow) drawCircle(
            Brush.radialGradient(listOf(G.Blue.copy(alpha = 0.42f + lv * 0.2f), G.Violet.copy(alpha = 0.12f), Color.Transparent), c, r * 1.42f),
            r * 1.42f, c
        )
        val clip = Path().apply { addOval(Rect(c, r)) }
        clipPath(clip) {
            drawCircle(G.OrbDeep, r, c)
            blob(G.Blue, c, t, r * 0.34f, r * 0.98f)
            blob(G.Violet, c, t * 1.3f + 2.1f, r * 0.42f, r * 0.92f)
            blob(G.Mint, c, -t * 0.8f + 4f, r * 0.46f, r * 0.72f)
            blob(G.BlueLight, c, t * 0.6f + 1f, r * 0.2f, r * 0.5f)
            // dalgalar
            val speakPulse = if (mode == OrbMode.Speaking) 0.65f + 0.35f * sin(t * 6f) else 1f
            val amp = r * 0.32f * waveStrength * speakPulse
            wave(c, r, amp, phase, 1f, Color.White.copy(alpha = 0.9f), r * 0.035f)
            wave(c, r, amp * 0.6f, phase * 1.35f + 1.2f, -1f, Color.White.copy(alpha = 0.4f), r * 0.024f)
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

private fun DrawScope.wave(c: Offset, r: Float, amp: Float, phase: Float, dir: Float, color: Color, width: Float) {
    val path = Path()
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
