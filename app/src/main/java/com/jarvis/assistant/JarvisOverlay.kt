package com.jarvis.assistant

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import kotlin.math.min

/** Blue Iron-Man style arc-reactor that appears over every app while Jarvis is awake. */
object JarvisOverlay {
    private val main = Handler(Looper.getMainLooper())
    private var current: ReactorView? = null

    fun show(ctx: Context) {
        main.post {
            if (current != null) return@post
            val app = ctx.applicationContext
            if (!Settings.canDrawOverlays(app)) return@post
            val wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val size = (300 * app.resources.displayMetrics.density).toInt()
            val lp = WindowManager.LayoutParams(
                size, size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.CENTER
            val v = ReactorView(app)
            try {
                v.alpha = 0f
                wm.addView(v, lp)
                v.animate().alpha(1f).setDuration(250).start()
                current = v
            } catch (e: Exception) {
                // no overlay permission or window error: silently skip the light
            }
        }
    }

    fun hide() {
        main.post {
            val v = current ?: return@post
            current = null
            v.animate().alpha(0f).setDuration(250).withEndAction {
                runCatching {
                    (v.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(v)
                }
            }.start()
        }
    }
}

class ReactorView(ctx: Context) : View(ctx) {

    private var angle = 0f
    private val anim = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 2800
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { angle = it.animatedValue as Float; invalidate() }
    }

    private val cyan = Color.parseColor("#00E5FF")
    private val deep = Color.parseColor("#0091EA")
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        maskFilter = BlurMaskFilter(16f, BlurMaskFilter.Blur.NORMAL)
    }
    private val core = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null) // needed for the blur glow
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        anim.start()
    }

    override fun onDetachedFromWindow() {
        anim.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val u = min(w, h) / 300f
        core.shader = RadialGradient(
            w / 2f, h / 2f, 56f * u,
            intArrayOf(Color.WHITE, Color.argb(230, 0, 229, 255), Color.argb(0, 0, 145, 234)),
            floatArrayOf(0f, 0.4f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    private fun ring(c: Canvas, cx: Float, cy: Float, r: Float, start: Float, sweep: Float, count: Int, w: Float, color: Int) {
        rect.set(cx - r, cy - r, cx + r, cy + r)
        arc.strokeWidth = w
        arc.color = color
        glow.strokeWidth = w * 2.2f
        glow.color = color
        val step = 360f / count
        for (i in 0 until count) {
            val s = start + i * step
            c.drawArc(rect, s, sweep, false, glow)
            c.drawArc(rect, s, sweep, false, arc)
        }
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val u = min(width, height) / 300f
        val pulse = 0.5f + 0.5f * Math.sin(Math.toRadians(angle * 2.0)).toFloat()

        c.save()
        val s = 0.92f + 0.12f * pulse
        c.scale(s, s, cx, cy)
        c.drawCircle(cx, cy, 56f * u, core)
        c.restore()

        ring(c, cx, cy, 70f * u, angle, 70f, 3, 7f * u, cyan)
        ring(c, cx, cy, 92f * u, -angle * 1.4f, 40f, 4, 5f * u, deep)
        ring(c, cx, cy, 110f * u, angle * 0.6f + 45f, 110f, 2, 4f * u, cyan)
        ring(c, cx, cy, 124f * u, -angle * 0.8f, 8f, 12, 3f * u, deep)
    }
}
