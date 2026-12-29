package com.iranunlocked.vpn.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import com.iranunlocked.vpn.R
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** Round flag: draws a flag emoji scaled to cover a circle. */
class FlagView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    var emoji: String = "🌐"
        set(v) { field = v; invalidate() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    private val bounds = Rect()
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x22000000
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = min(w, h) / 2f
        clip.reset()
        clip.addCircle(w / 2, h / 2, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clip)
        canvas.drawColor(context.getColor(R.color.primary_light))
        // measure at a reference size, then scale so the glyph covers the circle
        paint.textSize = 88f
        paint.getTextBounds(emoji, 0, emoji.length, bounds)
        if (bounds.width() > 0 && bounds.height() > 0) {
            val isFlag = emoji != "🌐"
            val scale = if (isFlag) (2 * r) / min(bounds.width(), bounds.height()) * 1.12f
            else (2 * r) * 0.7f / bounds.height()
            paint.textSize = 88f * scale
            paint.getTextBounds(emoji, 0, emoji.length, bounds)
            val x = w / 2 - bounds.exactCenterX()
            val y = h / 2 - bounds.exactCenterY()
            canvas.drawText(emoji, x, y, paint)
        }
        canvas.restore()
        ring.strokeWidth = resources.displayMetrics.density
        canvas.drawCircle(w / 2, h / 2, r - ring.strokeWidth / 2, ring)
    }
}

/**
 * "Reactor" connect button.
 * OFF: dim bezel and dark glass core. CONNECTING: bezel chase, counter-rotating energy rings,
 * particles spiralling into the core. ON: shockwave, then a living plasma core and a lit bezel.
 * Everything is drawn with gradients (no shadow layers) so it stays hardware accelerated.
 */
class ConnectButton @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    enum class State { OFF, CONNECTING, ON }

    var state: State = State.OFF
        set(v) {
            if (v == State.ON && field != State.ON && isAttachedToWindow) boom = 1f
            field = v
            invalidate()
        }

    private class Particle(var a: Float, var r: Float, val v: Float, val size: Float)

    private val particles = ArrayList<Particle>()
    private val rnd = java.util.Random()
    private var time = 0f
    private var fill = 0f
    private var boom = 0f
    private var pressScale = 1f
    private var lastFrame = 0L

    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val clip = Path()
    private val oval = RectF()
    private val matrix = android.graphics.Matrix()

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { step() }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); lastFrame = 0L; animator.start() }
    override fun onDetachedFromWindow() { animator.cancel(); super.onDetachedFromWindow() }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pressScale = 0.96f; invalidate() }
            MotionEvent.ACTION_UP -> {
                pressScale = 1f; invalidate()
                performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                performClick()
            }
            MotionEvent.ACTION_CANCEL -> { pressScale = 1f; invalidate() }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private fun step() {
        val now = System.nanoTime()
        val dt = if (lastFrame == 0L) 0.016f else ((now - lastFrame) / 1e9f).coerceIn(0f, 0.05f)
        lastFrame = now
        time += dt
        val target = when (state) { State.ON -> 1f; State.CONNECTING -> 0.25f; State.OFF -> 0f }
        fill += (target - fill) * (dt * 3.5f).coerceAtMost(1f)
        boom = (boom - dt * 1.6f).coerceAtLeast(0f)

        val outer = min(width, height) / 2f
        if (state == State.CONNECTING) {
            repeat(2) {
                if (rnd.nextFloat() < 0.9f) particles.add(Particle(rnd.nextFloat() * 6.283f, outer * 0.94f,
                    outer * (0.37f + rnd.nextFloat() * 0.25f), outer * (0.006f + rnd.nextFloat() * 0.009f)))
            }
        }
        val core = outer * 0.42f
        val it = particles.iterator()
        while (it.hasNext()) {
            val p = it.next()
            p.r -= p.v * dt
            p.a += dt * 2.2f
            if (p.r < core) it.remove()
        }
        invalidate()
    }

    /** theme text color with alpha: grey ticks on light backgrounds, white-ish on dark */
    private fun idle(a: Float): Int {
        val c = context.getColor(R.color.text)
        return Color.argb((a * 255).toInt(), Color.red(c), Color.green(c), Color.blue(c))
    }

    private fun argb(a: Float, r: Int, g: Int, b: Int) =
        Color.argb((a.coerceIn(0f, 1f) * 255).toInt(), r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))

    private fun isLightTheme(): Boolean {
        val mode = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        return mode != android.content.res.Configuration.UI_MODE_NIGHT_YES
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        val cx = width / 2f
        val cy = height / 2f
        val outer = min(width, height) / 2f * pressScale
        if (outer < 1f) return
        val r = outer * 0.42f

        val light = isLightTheme()

        // ---- soft bloom behind everything
        val bloomA = if (light) 0.18f + 0.50f * fill * (0.85f + 0.15f * sin(time * 2f))
                     else 0.06f + 0.30f * fill * (0.85f + 0.15f * sin(time * 2f))
        fillP.shader = RadialGradient(cx, cy, outer, intArrayOf(argb(bloomA, 240, 56, 78), argb(0f, 240, 56, 78)),
            floatArrayOf(0.35f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, outer, fillP)
        // ---- subtle dark vignette behind core for light theme (so glass stands out)
        if (light) {
            val va = 0.08f + 0.06f * fill
            fillP.shader = RadialGradient(cx, cy, outer * 0.70f,
                intArrayOf(argb(va, 30, 30, 40), argb(0f, 30, 30, 40)),
                floatArrayOf(0.55f, 1f), Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, outer * 0.70f, fillP)
        }

        // ---- bezel ticks
        val n = 96
        for (i in 0 until n) {
            val a = i / n.toFloat() * 2 * PI.toFloat() - PI.toFloat() / 2
            val frac = i / n.toFloat()
            val on = when (state) {
                State.OFF -> 0f
                State.CONNECTING -> (1f - (((frac - (time * 0.9f) % 1f) + 1f) % 1f) * 5f).coerceAtLeast(0f)
                State.ON -> 0.35f + 0.65f * Math.pow(kotlin.math.max(0.0, kotlin.math.cos((frac - time * 0.15f) * 2 * PI)), 6.0).toFloat()
            }
            val major = i % 8 == 0
            val r1 = outer * 0.82f
            val r2 = outer * (if (major) 0.90f else 0.875f)
            tick.strokeWidth = outer * (if (major) 0.016f else 0.009f)
            tick.color = if (on > 0.2f) argb(on, 255, (70 + on * 110).toInt(), 90)
                         else idle(if (light) 0.38f else 0.14f)
            val ca = kotlin.math.cos(a)
            val sa = sin(a)
            canvas.drawLine(cx + ca * r1, cy + sa * r1, cx + ca * r2, cy + sa * r2, tick)
        }

        // ---- energy rings (counter-rotating comet arcs)
        val speed = when (state) { State.CONNECTING -> 2.4f; State.ON -> 0.6f; State.OFF -> 0.15f }
        val rings = arrayOf(floatArrayOf(0.53f, 1f, 1.3f), floatArrayOf(0.62f, -1.4f, 0.8f), floatArrayOf(0.71f, 0.8f, 2.0f))
        for ((k, rg) in rings.withIndex()) {
            val radius = outer * rg[0]
            val rot = Math.toDegrees((time * speed * rg[1] + k).toDouble()).toFloat()
            val width = outer * (if (k == 1) 0.010f else 0.019f)
            oval.set(cx - radius, cy - radius, cx + radius, cy + radius)
            if (state == State.OFF) {
                ring.shader = null
                ring.color = idle(if (light) 0.32f else 0.10f)
                ring.strokeWidth = width
                canvas.drawCircle(cx, cy, radius, ring)
                continue
            }
            val a = if (state == State.CONNECTING) 0.9f else 0.7f
            val sweep = SweepGradient(cx, cy,
                intArrayOf(argb(a, 255, 80, 90), argb(0f, 255, 170, 90), argb(0f, 255, 80, 90)),
                floatArrayOf(0f, rg[2] / 6.283f, 1f))
            matrix.setRotate(rot, cx, cy)
            sweep.setLocalMatrix(matrix)
            ring.shader = sweep
            // wide faint pass = glow, thin pass = core of the beam
            ring.strokeWidth = width * 3.2f
            ring.alpha = 70
            canvas.drawCircle(cx, cy, radius, ring)
            ring.strokeWidth = width
            ring.alpha = 255
            canvas.drawCircle(cx, cy, radius, ring)
        }
        ring.shader = null

        // ---- particles spiralling in
        fillP.shader = null
        for (p in particles) {
            fillP.color = argb(((outer * 0.94f - p.r) / (outer * 0.2f)).coerceIn(0f, 1f), 255, 180, 160)
            canvas.drawCircle(cx + kotlin.math.cos(p.a) * p.r, cy + sin(p.a) * p.r, p.size, fillP)
        }

        // ---- glass core
        // the core is always dark glass, in light and dark theme
        fillP.shader = RadialGradient(cx - r * 0.3f, cy - r * 0.4f, r * 1.2f,
            0xFF2E2F37.toInt(), 0xFF0E0E12.toInt(), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r, fillP)

        // ---- plasma (three drifting hot spots, clipped to the core)
        if (fill > 0.02f) {
            clip.reset()
            clip.addCircle(cx, cy, r, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clip)
            val cols = arrayOf(intArrayOf(255, 70, 80), intArrayOf(255, 140, 70), intArrayOf(240, 40, 60))
            for (k in 0 until 3) {
                val a = time * (0.7f + k * 0.4f) * (if (k % 2 == 1) -1 else 1) + k * 2
                val px = cx + kotlin.math.cos(a) * r * 0.35f
                val py = cy + sin(a) * r * 0.35f
                fillP.shader = RadialGradient(px, py, r * 1.1f,
                    intArrayOf(argb(0.85f * fill, cols[k][0], cols[k][1], cols[k][2]), argb(0f, 120, 10, 25)),
                    null, Shader.TileMode.CLAMP)
                canvas.drawRect(cx - r, cy - r, cx + r, cy + r, fillP)
            }
            canvas.restore()
        }

        // ---- specular highlight + rim
        fillP.shader = LinearGradient(cx, cy - r, cx, cy, argb(0.18f, 255, 255, 255), argb(0f, 255, 255, 255), Shader.TileMode.CLAMP)
        oval.set(cx - r * 0.62f, cy - r * 0.83f, cx + r * 0.62f, cy - r * 0.07f)
        canvas.drawOval(oval, fillP)
        fillP.shader = null
        line.strokeWidth = outer * 0.004f
        line.color = argb(0.12f, 255, 255, 255)
        canvas.drawCircle(cx, cy, r, line)

        // ---- shockwave
        if (boom > 0f) {
            line.strokeWidth = outer * 0.03f * boom
            line.color = argb(boom, 255, 200, 190)
            canvas.drawCircle(cx, cy, r + (1 - boom) * outer * 0.72f, line)
            fillP.color = argb(boom * 0.35f, 255, 255, 255)
            canvas.drawCircle(cx, cy, r, fillP)
        }

        // ---- power icon (with a soft halo when lit)
        val ir = r * 0.32f
        val lit = fill > 0.45f
        if (lit) {
            fillP.shader = RadialGradient(cx, cy, ir * 2f, argb(0.45f, 255, 120, 130), argb(0f, 255, 120, 130), Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, ir * 2f, fillP)
            fillP.shader = null
        }
        icon.strokeWidth = r * 0.09f
        icon.color = if (lit) Color.WHITE else 0xFF8A8C96.toInt()
        oval.set(cx - ir, cy - ir, cx + ir, cy + ir)
        canvas.drawArc(oval, -55f, 290f, false, icon)
        canvas.drawLine(cx, cy - r * 0.42f, cx, cy - r * 0.10f, icon)
    }
}
