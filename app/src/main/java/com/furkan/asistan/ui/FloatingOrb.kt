package com.furkan.asistan.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import com.furkan.asistan.conversation.ConversationEngine
import com.furkan.asistan.conversation.Phase
import com.furkan.asistan.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/**
 * Konuşma balonu: Yakamoz başka bir uygulamanın üstündeyken uyandırılınca ekranın altında küçük ışık küresi,
 * duyduğu sözler ve cevap görünür; onay sorusunda Evet/İptal düğmeleri çıkar. Küreye dokununca susar.
 * "Üstte gösterme" izni ister (zaten arama/alarm için isteniyordu). Kendi ekranımız açıkken gösterilmez.
 * Bilinçli olarak düz View: servis bağlamında Compose yaşam döngüsü kurmak gerekmez, hafiftir.
 */
class FloatingOrb(private val context: Context, private val engine: ConversationEngine, private val settings: AppSettings) {

    private val wm = context.getSystemService(WindowManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val dp = context.resources.displayMetrics.density
    private var root: LinearLayout? = null
    private lateinit var orb: OrbView
    private lateinit var label: TextView
    private lateinit var buttons: LinearLayout
    private val hide = Runnable { remove() }

    fun start() {
        scope.launch { engine.state.collect { runCatching { render() }.onFailure { e -> Log.w(TAG, "konuşma balonu", e); remove() } } }
        scope.launch { visible.collect { runCatching { render() }.onFailure { e -> Log.w(TAG, "konuşma balonu", e); remove() } } }
        scope.launch { engine.level.collect { if (root != null) orb.level = it } }
    }

    private fun render() {
        val st = engine.state.value
        val busy = st.sessionActive || st.phase != Phase.IDLE
        if (visible.value || !settings.floatingOrb) { remove(); return }
        if (!busy && st.pendingQuestion == null) { root?.let { it.removeCallbacks(hide); it.postDelayed(hide, 1600) }; return }
        if (root == null && !show()) return
        root?.removeCallbacks(hide)
        orb.phase = st.phase
        val last = st.messages.lastOrNull()
        label.text = when {
            st.pendingQuestion != null -> st.pendingQuestion
            st.phase == Phase.LISTENING -> st.partial.ifBlank { "Dinliyorum…" }
            st.phase == Phase.THINKING -> last?.takeIf { it.fromUser }?.text ?: "Düşünüyorum…"
            else -> last?.text ?: ""
        }
        label.setTextColor(if (st.phase == Phase.LISTENING && st.partial.isBlank()) 0xFF8E93A8.toInt() else 0xFFECEEF7.toInt())
        buttons.visibility = if (st.pendingQuestion != null) View.VISIBLE else View.GONE
    }

    private fun show(): Boolean {
        if (!Settings.canDrawOverlays(context)) { Log.i(TAG, "konuşma balonu: üstte gösterme izni yok"); return false }
        orb = OrbView(context).apply {
            layoutParams = LinearLayout.LayoutParams(px(52), px(52))
            contentDescription = "Yakamoz'u durdur"
            setOnClickListener { engine.endSession(say = null) }
        }
        label = TextView(context).apply {
            textSize = 16f; maxLines = 5; ellipsize = TextUtils.TruncateAt.END
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(px(14), 0, px(6), 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; addView(orb); addView(label) }
        buttons = LinearLayout(context).apply {
            setPadding(0, px(10), 0, 0)
            addView(button("Evet, yap", 0xFFC9A7FF.toInt(), 0xFF1A1033.toInt()) { engine.answerConfirmation(true) })
            addView(View(context), LinearLayout.LayoutParams(px(10), 1))
            addView(button("İptal", 0xFF2A2D3E.toInt(), 0xFFECEEF7.toInt()) { engine.answerConfirmation(false) })
        }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(12), px(12), px(14), px(12))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xF51B1A3A.toInt(), 0xF5101220.toInt())).apply {
                cornerRadius = 30 * dp; setStroke(px(1), 0x553B3766)
            }
            elevation = 12 * dp
            addView(row); addView(buttons)
        }
        val holder = LinearLayout(context).apply {
            setPadding(px(14), px(14), px(14), px(14)); clipToPadding = false
            addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // Odak alınmaz: alttaki uygulama ve erişilebilirlik görevleri çalışmaya devam eder
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.BOTTOM; y = px(28); title = "Yakamoz" }
        return runCatching {
            wm.addView(holder, lp)
            root = holder; showing = true; testView = holder
            card.alpha = 0f; card.translationY = 60 * dp
            card.animate().alpha(1f).translationY(0f).setDuration(260).setInterpolator(DecelerateInterpolator()).start()
            true
        }.getOrElse { Log.w(TAG, "konuşma balonu gösterilemedi", it); false }
    }

    private fun button(text: String, bg: Int, fg: Int, onClick: () -> Unit) = TextView(context).apply {
        this.text = text; textSize = 15f; setTextColor(fg); gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        background = GradientDrawable().apply { cornerRadius = 24 * dp; setColor(bg) }
        layoutParams = LinearLayout.LayoutParams(0, px(48), 1f)
        setOnClickListener { onClick() }
    }

    private fun remove() {
        val r = root ?: return
        root = null; showing = false; testView = null
        r.removeCallbacks(hide)
        runCatching { wm.removeView(r) }
    }

    private fun px(v: Int) = (v * dp).toInt()

    /** Küçük ışık küresi (ana ekrandakinin sade hali) */
    private class OrbView(c: Context) : View(c) {
        var phase = Phase.IDLE
        var level = 0f
        private var t = 0f
        private var shown = 0f
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private var shader: RadialGradient? = null
        private val path = android.graphics.Path()
        private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1500; repeatCount = ValueAnimator.INFINITE; interpolator = null
            addUpdateListener { t = it.animatedFraction; invalidate() }
        }
        override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
        override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            shader = RadialGradient(w * 0.36f, h * 0.30f, w * 0.75f,
                intArrayOf(0xFFC4D7FF.toInt(), 0xFF8AB4FF.toInt(), 0xFF9B7BFF.toInt(), 0xFF241F4E.toInt()), floatArrayOf(0f, 0.3f, 0.65f, 1f), Shader.TileMode.CLAMP)
        }
        override fun onDraw(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f
            shown += ((if (phase == Phase.LISTENING) level else 0f) - shown) * 0.25f
            val r = width * (0.40f + 0.08f * shown)
            p.shader = shader; c.drawCircle(cx, cy, r, p)
            val amp = r * when (phase) { Phase.LISTENING -> 0.15f + 0.45f * shown; Phase.SPEAKING -> 0.38f; Phase.THINKING -> 0.18f; Phase.IDLE -> 0.05f }
            line.strokeWidth = r * 0.09f
            path.rewind()
            for (i in 0..24) {
                val f = i / 24f
                val x = cx - r * 0.78f + r * 1.56f * f
                val y = cy + amp * sin(f * PI).toFloat() * sin(f * 3 * PI + t * 2 * PI).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            c.drawPath(path, line)
        }
    }

    companion object {
        private const val TAG = "Asistan"
        @Volatile var showing = false; private set
        /** Yalnızca cihaz testinin görüntü alması için */
        @Volatile internal var testView: View? = null; private set
        /** Kendi ekranımız önde mi (MainActivity bildirir) */
        val visible = kotlinx.coroutines.flow.MutableStateFlow(false)
    }
}
