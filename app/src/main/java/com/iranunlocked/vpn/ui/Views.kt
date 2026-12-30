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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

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
 * Engine-aware connect button with 5 unique visual styles:
 *   V2Ray  → Reactor (enhanced: 8 arcs, sparks, particles)
 *   OpenVPN → Fire Shield (flames, sparks, ember rings)
 *   Psiphon → Hex Grid (hexagonal force field, pulse wave)
 *   Aether  → DNA Helix (double helix, energy particles)
 *   Firefox → Trailing Particles (orbiting particles with trails)
 */
class ConnectButton @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    enum class State { OFF, CONNECTING, ON }

    var state: State = State.OFF
        set(v) {
            if (v == State.ON && field != State.ON && isAttachedToWindow) boom = 1f
            field = v
            invalidate()
        }

    /** Set this to match [com.iranunlocked.vpn.data.Store.engine]. */
    var engine: String = "v2ray"
        set(v) { field = v; invalidate() }

    // ---- shared animation state ----
    private val rnd = java.util.Random()
    private var time = 0f
    private var fill = 0f
    private var boom = 0f
    private var pressScale = 1f
    private var lastFrame = 0L

    // ---- shared paints ----
    private val p1 = Paint(Paint.ANTI_ALIAS_FLAG)
    private val p2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val p3 = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val pIcon = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val clipPath = Path()
    private val oval = RectF()
    private val mtx = android.graphics.Matrix()

    // ---- V2Ray particles ----
    private class VParticle(var a: Float, var r: Float, val v: Float, val size: Float)
    private val v2Particles = ArrayList<VParticle>()

    // ---- Psiphon hex grid (lazy init) ----
    private data class Hex(val x: Float, val y: Float, val d: Float, val phase: Float, var on: Float = 0f)
    private var hexes: List<Hex>? = null

    // ---- Aether DNA energy particles ----
    private data class EParticle(val a0: Float, val r: Float, val sp: Float)
    private val dnaParticles = ArrayList<EParticle>().apply {
        for (i in 0 until 20) add(EParticle(rnd.nextFloat() * 6.283f, 0.35f + rnd.nextFloat() * 0.42f, 0.7f + rnd.nextFloat() * 1.5f))
    }

    // ---- Firefox trailing particles ----
    private class TParticle(val a0: Float, val r: Float, val sp: Float, val sz: Float) {
        var a = a0
        val trail = ArrayList<FloatArray>() // [x, y] pairs
        val maxTrail = 14
        fun update(cx: Float, cy: Float, outer: Float) {
            a += sp * 0.016f
            val x = cx + cos(a) * r * outer
            val y = cy + sin(a) * r * outer
            trail.add(0, floatArrayOf(x, y))
            if (trail.size > maxTrail) trail.removeAt(trail.size - 1)
        }
    }
    private val fxParticles = ArrayList<TParticle>().apply {
        val r = java.util.Random()
        for (i in 0 until 22) add(TParticle(r.nextFloat() * 6.283f, 0.28f + r.nextFloat() * 0.48f,
            0.4f + r.nextFloat() * 1.2f, 0.014f + r.nextFloat() * 0.018f))
    }

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000; repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { step() }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); lastFrame = 0L; animator.start() }
    override fun onDetachedFromWindow() { animator.cancel(); super.onDetachedFromWindow() }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pressScale = 0.96f; invalidate() }
            MotionEvent.ACTION_UP -> { pressScale = 1f; invalidate(); performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); performClick() }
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
        val target = when (state) { State.ON -> 1f; State.CONNECTING -> 0.3f; State.OFF -> 0f }
        fill += (target - fill) * (dt * 3.5f).coerceAtMost(1f)
        boom = (boom - dt * 1.6f).coerceAtLeast(0f)

        // V2Ray particles
        if (engine == "v2ray") {
            val outer = min(width, height) / 2f
            if (state == State.CONNECTING) {
                repeat(2) {
                    if (rnd.nextFloat() < 0.9f) v2Particles.add(VParticle(rnd.nextFloat() * 6.283f, outer * 0.94f,
                        outer * (0.37f + rnd.nextFloat() * 0.25f), outer * (0.006f + rnd.nextFloat() * 0.009f)))
                }
            }
            val core = outer * 0.42f
            val it = v2Particles.iterator()
            while (it.hasNext()) { val p = it.next(); p.r -= p.v * dt; p.a += dt * 2.2f; if (p.r < core) it.remove() }
        }
        invalidate()
    }

    private val isDark get() = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES

    private fun argb(a: Float, r: Int, g: Int, b: Int) =
        Color.argb((a.coerceIn(0f, 1f) * 255).toInt(), r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        val cx = width / 2f; val cy = height / 2f
        val outer = min(width, height) / 2f * pressScale
        if (outer < 1f) return

        when (engine) {
            "v2ray" -> drawV2Ray(canvas, cx, cy, outer)
            "openvpn" -> drawOpenVpn(canvas, cx, cy, outer)
            "psiphon" -> drawPsiphon(canvas, cx, cy, outer)
            "aether" -> drawAether(canvas, cx, cy, outer)
            "firefox" -> drawFirefox(canvas, cx, cy, outer)
            else -> drawV2Ray(canvas, cx, cy, outer)
        }
    }

    // ==================== POWER ICON (shared) ====================
    private fun drawPowerIcon(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        val ir = r * 0.32f
        pIcon.strokeWidth = r * 0.09f
        pIcon.color = color
        oval.set(cx - ir, cy - ir, cx + ir, cy + ir)
        canvas.drawArc(oval, -55f, 290f, false, pIcon)
        canvas.drawLine(cx, cy - r * 0.42f, cx, cy - r * 0.10f, pIcon)
    }

    // ==================== V2RAY: REACTOR ====================
    private fun drawV2Ray(canvas: Canvas, cx: Float, cy: Float, outer: Float) {
        val r = outer * 0.42f

        // ---- bezel ticks (10 total: 5 large + 5 small, alternating)
        val n = 10
        for (i in 0 until n) {
            val a = i / n.toFloat() * 2 * PI.toFloat() - PI.toFloat() / 2
            val frac = i / n.toFloat()
            val on = when (state) {
                State.OFF -> 0f
                State.CONNECTING -> (1f - (((frac - (time * 0.9f) % 1f) + 1f) % 1f) * 5f).coerceAtLeast(0f)
                State.ON -> 0.35f + 0.65f * Math.pow(kotlin.math.max(0.0, cos((frac - time * 0.15f) * 2 * PI)).toDouble(), 6.0).toFloat()
            }
            val major = i % 2 == 0  // 5 large, 5 small
            val r1 = outer * 0.80f
            val r2 = outer * (if (major) 0.93f else 0.88f)
            p2.strokeWidth = outer * (if (major) 0.028f else 0.016f)
            val offAlpha = 0.90f + 0.10f * sin(time * 0.8f + i * 0.6f).toFloat()
            p2.color = if (on > 0.2f) (if (isDark) argb(on, 100, (180 + on * 40).toInt(), 255) else argb(0.9f + on * 0.1f, 0, (20 + on * 30).toInt(), (100 + on * 40).toInt()))
                       else if (isDark) argb(offAlpha, 180, 225, 255) else argb(1f, 0, 30, 130)
            canvas.drawLine(cx + cos(a) * r1, cy + sin(a) * r1, cx + cos(a) * r2, cy + sin(a) * r2, p2)
        }

        // ---- rotating bezel arcs (10 segments: 5 large + 5 small, spinning)
        for (i in 0 until 10) {
            val major = i % 2 == 0
            val arcRad = outer * (if (major) 0.76f else 0.73f)
            val baseA = i / 10f * 360f + time * 35f * (if (i % 2 == 0) 1 else -1)
            oval.set(cx - arcRad, cy - arcRad, cx + arcRad, cy + arcRad)
            p2.strokeWidth = outer * (if (major) 0.018f else 0.010f)
            val sweep = if (major) 20f else 12f
            val on = when (state) {
                State.OFF -> 0.15f + 0.1f * sin(time * 0.8f + i * 0.6f).toFloat()
                State.CONNECTING -> 0.5f + 0.5f * sin(time * 4f + i * 0.63f).toFloat()
                State.ON -> 0.4f + 0.4f * sin(time * 1.5f + i * 0.63f).toFloat()
            }
            p2.color = if (isDark) argb(0.70f + on * 0.30f, 130, 210, 255) else argb(1f, 0, 25, 120)
            canvas.drawArc(oval, baseA, sweep, false, p2)
        }

        // ---- energy arcs (8 counter-rotating, active)
        if (fill > 0.05f) {
            for (i in 0 until 8) {
                val baseA = i / 8f * 2 * PI.toFloat() + time * (1.5f + i * 0.3f) * (if (i % 2 == 0) 1 else -1)
                val arcR = outer * (0.76f - i * 0.025f)
                val sweep = 18f + 8f * sin(time * 2f + i).toFloat()
                oval.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR)
                val startDeg = Math.toDegrees(baseA.toDouble()).toFloat()
                val sweep2 = SweepGradient(cx, cy,
                    intArrayOf(argb(0f, 60, 180, 255), argb(0.6f * fill, 100, 200, 255), argb(0f, 60, 180, 255)),
                    floatArrayOf(0f, 0.5f, 1f))
                mtx.setRotate(startDeg, cx, cy)
                sweep2.setLocalMatrix(mtx)
                p2.shader = sweep2
                p2.strokeWidth = outer * 0.015f
                canvas.drawArc(oval, startDeg, sweep, false, p2)
                p2.shader = null
            }
        }

        // ---- connecting sparks
        if (state == State.CONNECTING) {
            p1.shader = null
            for (i in 0 until 20) {
                val a = time * 6f + i / 20f * 2 * PI.toFloat()
                val sr = outer * 0.7f + sin(time * 8f + i * 1.5f).toFloat() * outer * 0.12f
                p1.color = argb(0.3f + rnd.nextFloat() * 0.4f, 150, 220, 255)
                canvas.drawCircle(cx + cos(a) * sr, cy + sin(a) * sr, outer * (0.005f + rnd.nextFloat() * 0.008f), p1)
            }
        }

        // ---- particles spiralling in
        p1.shader = null
        for (p in v2Particles) {
            p1.color = argb(((outer * 0.94f - p.r) / (outer * 0.2f)).coerceIn(0f, 1f), 100, 200, 255)
            canvas.drawCircle(cx + cos(p.a) * p.r, cy + sin(p.a) * p.r, p.size, p1)
        }

        // ---- glass core
        p1.shader = RadialGradient(cx - r * 0.3f, cy - r * 0.4f, r * 1.2f, 0xFF1a2a38.toInt(), 0xFF0a1520.toInt(), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r, p1)

        // ---- plasma
        if (fill > 0.02f) {
            clipPath.reset(); clipPath.addCircle(cx, cy, r, Path.Direction.CW)
            canvas.save(); canvas.clipPath(clipPath)
            val cols = arrayOf(intArrayOf(80, 180, 255), intArrayOf(100, 200, 255), intArrayOf(60, 160, 240))
            for (k in 0 until 3) {
                val a = time * (0.7f + k * 0.4f) * (if (k % 2 == 1) -1 else 1) + k * 2
                val px = cx + cos(a) * r * 0.35f; val py = cy + sin(a) * r * 0.35f
                p1.shader = RadialGradient(px, py, r * 1.1f,
                    intArrayOf(argb(0.85f * fill, cols[k][0], cols[k][1], cols[k][2]), argb(0f, 20, 40, 80)), null, Shader.TileMode.CLAMP)
                canvas.drawRect(cx - r, cy - r, cx + r, cy + r, p1)
            }
            canvas.restore()
        }

        // core glow when off
        if (fill <= 0.02f) {
            val coreAlpha = if (isDark) 0.70f + 0.15f * sin(time * 1.2f).toFloat() else 1f
            p1.shader = RadialGradient(cx, cy, r, argb(coreAlpha, if (isDark) 120 else 0, if (isDark) 210 else 60, if (isDark) 255 else 160), argb(0f, 0, 0, 0), Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, r, p1)
        }

        // ---- specular + rim
        p1.shader = LinearGradient(cx, cy - r, cx, cy, argb(0.38f, 255, 255, 255), argb(0f, 255, 255, 255), Shader.TileMode.CLAMP)
        oval.set(cx - r * 0.62f, cy - r * 0.83f, cx + r * 0.62f, cy - r * 0.07f)
        canvas.drawOval(oval, p1); p1.shader = null
        p3.strokeWidth = outer * 0.004f; p3.color = argb(0.12f, 255, 255, 255)
        canvas.drawCircle(cx, cy, r, p3)

        // ---- shockwave
        if (boom > 0f) {
            p3.strokeWidth = outer * 0.03f * boom; p3.color = argb(boom, 150, 220, 255)
            canvas.drawCircle(cx, cy, r + (1 - boom) * outer * 0.72f, p3)
            p1.shader = null; p1.color = argb(boom * 0.35f, 255, 255, 255)
            canvas.drawCircle(cx, cy, r, p1)
        }

        // ---- power icon
        val lit = fill > 0.45f
        if (lit) {
            p1.shader = RadialGradient(cx, cy, r * 0.64f, argb(0.45f, 100, 200, 255), argb(0f, 100, 200, 255), Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, r * 0.64f, p1); p1.shader = null
        }
        drawPowerIcon(canvas, cx, cy, r,
            if (lit) (if (isDark) argb(0.9f + 0.1f * sin(time * 3f).toFloat(), 200, 230, 255) else argb(1f, 0, 20, 120)) else if (isDark) argb(1f, 190, 230, 255) else argb(1f, 0, 30, 140))
    }

    // ==================== OPENVPN: FIRE SHIELD ====================
    private fun drawOpenVpn(canvas: Canvas, cx: Float, cy: Float, outer: Float) {
        val R = outer * 0.68f    // flames closer to center
        val coreR = outer * 0.28f

        // ---- idle ember wisps (visible when off)
        if (fill < 0.1f) {
            for (i in 0 until 40) {
                val a = i / 40f * 2 * PI.toFloat() + time * 0.1f
                val h = outer * (0.07f + sin(time * 0.6f + i * 0.5f).toFloat() * 0.04f)
                val bR = R
                p2.strokeWidth = outer * 0.012f
                p2.color = if (isDark) argb(0.75f + 0.15f * sin(time * 0.8f + i * 0.3f).toFloat(), 255, 160, 80) else argb(1f, 150, 35, 0)
                canvas.drawLine(cx + cos(a) * bR, cy + sin(a) * bR, cx + cos(a) * (bR + h), cy + sin(a) * (bR + h), p2)
            }
            // ember ring
            p2.strokeWidth = outer * 0.018f
            p2.color = if (isDark) argb(0.70f + 0.15f * sin(time * 0.7f).toFloat(), 255, 130, 50) else argb(1f, 140, 30, 0)
            canvas.drawCircle(cx, cy, R, p2)
        }

        // ---- active flames (80 tongues)
        if (fill > 0.01f) {
            p1.shader = null
            for (i in 0 until 80) {
                val baseA = i / 80f * 2 * PI.toFloat() + time * (if (state == State.CONNECTING) 0.8f else 0.2f)
                val h = (outer * 0.16f + sin(time * (2f + i % 5) + i * 0.4f).toFloat() * outer * 0.09f +
                        (if (state == State.CONNECTING) sin(time * 12f + i * 5f).toFloat() * outer * 0.07f else 0f)) * fill
                val bR = R
                val w = 0.04f + rnd.nextFloat() * 0.03f
                val x2 = cx + cos(baseA) * (bR + h); val y2 = cy + sin(baseA) * (bR + h)
                val x3 = cx + cos(baseA - w) * (bR + h * 0.3f); val y3 = cy + sin(baseA - w) * (bR + h * 0.3f)
                val x4 = cx + cos(baseA + w) * (bR + h * 0.3f); val y4 = cy + sin(baseA + w) * (bR + h * 0.3f)
                clipPath.reset()
                clipPath.moveTo(x3, y3)
                clipPath.quadTo(cx + cos(baseA - w * 0.4f) * (bR + h * 0.75f), cy + sin(baseA - w * 0.4f) * (bR + h * 0.75f), x2, y2)
                clipPath.quadTo(cx + cos(baseA + w * 0.4f) * (bR + h * 0.75f), cy + sin(baseA + w * 0.4f) * (bR + h * 0.75f), x4, y4)
                clipPath.close()
                val br = 0.5f + 0.5f * sin(time * 3f + i).toFloat()
                p1.color = if (isDark) argb(0.35f * fill, 255, (180 - br * 100).toInt(), (50 - br * 30).toInt()) else argb(0.85f * fill, 180, (100 - br * 60).toInt(), (20 - br * 10).toInt())
                canvas.drawPath(clipPath, p1)
            }
        }

        // ---- sparks flying out
        if (fill > 0.2f) {
            p1.shader = null
            for (i in 0 until 30) {
                val life = ((time * 0.5f + i * 0.033f) % 1f)
                val a = i * 0.209f + time * 0.3f
                val sr = R + life * outer * 0.3f
                p1.color = if (isDark) argb((1f - life) * fill * 0.7f, 255, (150 + rnd.nextInt(50)), 50) else argb((1f - life) * fill, 180, (80 + rnd.nextInt(30)), 0)
                canvas.drawCircle(cx + cos(a) * sr, cy + sin(a) * sr, outer * (0.005f + rnd.nextFloat() * 0.006f), p1)
            }
        }

        // ---- fire ring
        if (fill > 0.05f) {
            p2.strokeWidth = outer * (0.025f + fill * 0.02f)
            p2.color = if (isDark) argb(0.25f * fill + 0.1f * sin(time * 3f).toFloat() * fill, 255, 100, 30) else argb(0.80f * fill, 160, 50, 0)
            canvas.drawCircle(cx, cy, R, p2)
            // outer glow
            p2.strokeWidth = outer * 0.1f
            p2.color = if (isDark) argb(0.08f * fill, 255, 50, 10) else argb(0.30f * fill, 160, 30, 0)
            canvas.drawCircle(cx, cy, R, p2)
        }

        // ---- inner fire rings
        if (fill > 0.3f) {
            for (rIdx in 0 until 3) {
                val rr = R - outer * (0.12f + rIdx * 0.08f)
                clipPath.reset()
                for (i in 0..60) {
                    val a = i / 60f * 2 * PI.toFloat()
                    val wobble = sin(time * 3f + a * 4f + rIdx * 2f).toFloat() * outer * 0.02f * fill
                    val x = cx + cos(a) * (rr + wobble); val y = cy + sin(a) * (rr + wobble)
                    if (i == 0) clipPath.moveTo(x, y) else clipPath.lineTo(x, y)
                }
                p2.strokeWidth = outer * 0.006f
                p2.color = if (isDark) argb(0.15f * fill, 255, (80 + rIdx * 30), 20) else argb(0.60f * fill, 160, (40 + rIdx * 20), 0)
                canvas.drawPath(clipPath, p2)
            }
        }

        // ---- core with fire texture (not plain black)
        p1.shader = RadialGradient(cx, cy, coreR + outer * 0.03f,
            argb(1f, 80, 25, 10), argb(0.95f, 35, 10, 5), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, coreR + outer * 0.03f, p1)
        // inner fire texture: animated ember blobs
        for (i in 0 until 5) {
            val a = time * (0.4f + i * 0.15f) + i * 1.257f
            val fr = coreR * (0.25f + 0.2f * sin(time * 1.5f + i * 2f).toFloat())
            val fx = cx + cos(a) * fr; val fy = cy + sin(a) * fr
            val eAlpha = 0.30f + 0.15f * sin(time * 2f + i).toFloat()
            p1.shader = RadialGradient(fx, fy, coreR * 0.5f,
                argb(eAlpha, 255, 100, 20), argb(0f, 100, 20, 5), Shader.TileMode.CLAMP)
            canvas.drawCircle(fx, fy, coreR * 0.5f, p1)
        }
        // core border ring
        p2.strokeWidth = outer * 0.008f
        p2.color = if (isDark) argb(0.60f, 255, 120, 40) else argb(1f, 140, 35, 0)
        canvas.drawCircle(cx, cy, coreR, p2)

        // core glow
        val coreA = if (fill > 0.1f) 0.45f * fill * (0.7f + 0.3f * sin(time * 2f).toFloat()) else if (isDark) 0.65f + 0.15f * sin(time * 1.2f).toFloat() else 0.80f + 0.15f * sin(time * 1.2f).toFloat()
        p1.shader = RadialGradient(cx, cy, coreR, argb(coreA, if (isDark) 255 else 180, if (isDark) 130 else 50, if (isDark) 50 else 0), argb(0f, 0, 0, 0), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, coreR, p1); p1.shader = null

        // ---- shockwave
        if (boom > 0f) {
            p3.strokeWidth = outer * 0.03f * boom; p3.color = argb(boom, 255, 180, 100)
            canvas.drawCircle(cx, cy, coreR + (1 - boom) * outer * 0.6f, p3)
        }

        // ---- power icon
        drawPowerIcon(canvas, cx, cy, coreR,
            if (fill > 0.4f) argb(0.8f + 0.2f * sin(time * 3f).toFloat(), 255, 220, 180) else if (isDark) argb(1f, 255, 190, 120) else argb(1f, 140, 40, 0))
    }

    // ==================== PSIPHON: HEX GRID ====================
    private fun ensureHexes(cx: Float, cy: Float, outer: Float) {
        if (hexes != null) return
        val hexR = outer * 0.07f
        val list = ArrayList<Hex>()
        for (row in -6..6) for (col in -6..6) {
            val x = col * hexR * 1.7f + (row % 2) * hexR * 0.85f
            val y = row * hexR * 1.48f
            val d = sqrt(x * x + y * y)
            if (d < outer * 0.82f && d > outer * 0.2f)
                list.add(Hex(cx + x, cy + y, d, rnd.nextFloat() * 6.283f))
        }
        hexes = list
    }

    private fun drawHex(canvas: Canvas, x: Float, y: Float, r: Float) {
        clipPath.reset()
        for (i in 0 until 6) {
            val a = i * PI.toFloat() / 3f - PI.toFloat() / 6f
            if (i == 0) clipPath.moveTo(x + cos(a) * r, y + sin(a) * r)
            else clipPath.lineTo(x + cos(a) * r, y + sin(a) * r)
        }
        clipPath.close()
    }

    private fun drawPsiphon(canvas: Canvas, cx: Float, cy: Float, outer: Float) {
        ensureHexes(cx, cy, outer)
        val hexR = outer * 0.07f
        val coreR = outer * 0.25f
        val grid = hexes ?: return

        // update hex brightness
        for (h in grid) {
            if (state == State.OFF) {
                val wave = (sin(time * 0.6f - h.d / outer * 3f + h.phase).toFloat() + 1f) / 2f
                h.on += (wave * 0.40f - h.on) * 0.03f
            } else if (state == State.CONNECTING) {
                val wave = (sin(time * 4f - h.d / outer * 5f + h.phase).toFloat() + 1f) / 2f
                val target = if (wave > 0.6f) 0.9f else 0.1f
                h.on += (target - h.on) * 0.1f
            } else {
                h.on += (0.4f + 0.6f * (0.5f + 0.5f * sin(time * 1.5f + h.phase).toFloat()) - h.on) * 0.06f
            }
        }

        // draw hexes — darker grid lines, more orange fill
        p1.shader = null
        for (h in grid) {
            val b = if (state == State.OFF) h.on else h.on * fill
            val vis = kotlin.math.max(b, if (state == State.OFF) h.on else 0f)
            // orange fill inside hex
            drawHex(canvas, h.x, h.y, hexR * 0.82f)
            val fillAlpha = if (vis > 0.02f) vis * 0.35f else 0.08f
            p1.color = if (isDark) argb(fillAlpha, 255, (90 + vis * 60).toInt(), (20 + vis * 20).toInt())
                       else argb((fillAlpha * 2.5f + 0.25f).coerceAtMost(1f), 170, (40 + vis * 30).toInt(), 0)
            canvas.drawPath(clipPath, p1)
            // hex border lines — much more visible
            drawHex(canvas, h.x, h.y, hexR * 0.82f)
            p2.strokeWidth = outer * (0.005f + vis * 0.005f)
            p2.color = if (isDark) argb(0.45f + vis * 0.45f, 255, (100 + vis * 50).toInt(), (30 + vis * 20).toInt())
                       else argb(0.85f + vis * 0.15f, 130, (30 + vis * 25).toInt(), 0)
            canvas.drawPath(clipPath, p2)
            // center dot
            if (vis > 0.2f) {
                p1.color = argb(vis * 0.4f, 255, 200, 100)
                canvas.drawCircle(h.x, h.y, outer * 0.010f, p1)
            }
        }

        // animated glow wave across hexes
        val waveR = outer * ((time * 0.4f) % 1.5f) * 0.7f
        p2.strokeWidth = outer * 0.025f
        p2.color = if (isDark) argb(0.15f, 255, 150, 60) else argb(0.55f, 140, 40, 0)
        canvas.drawCircle(cx, cy, waveR, p2)

        // pulse wave (connecting)
        if (state == State.CONNECTING) {
            val pR = outer * ((time * 0.6f) % 1f) * 0.9f + outer * 0.15f
            p2.strokeWidth = outer * 0.015f
            p2.color = argb(0.3f * (1f - pR / (outer * 0.9f)), 255, 100, 40)
            canvas.drawCircle(cx, cy, pR, p2)
        }

        // floating particles
        if (fill > 0.15f) {
            p1.shader = null
            for (i in 0 until 25) {
                val a = i * 0.251f + time * (0.3f + i * 0.02f)
                val pr = outer * (0.25f + (i % 7) * 0.08f)
                p1.color = if (isDark) argb(0.25f * fill, 255, 120, 50) else argb(0.70f * fill, 150, 50, 0)
                canvas.drawCircle(cx + cos(a) * pr, cy + sin(a) * pr, outer * (0.006f + (i % 3) * 0.003f) * fill, p1)
            }
        }

        // outer glow
        if (fill > 0.1f) {
            p2.strokeWidth = outer * 0.08f
            p2.color = if (isDark) argb(0.06f * fill, 255, 80, 30) else argb(0.25f * fill, 140, 40, 0)
            canvas.drawCircle(cx, cy, outer * 0.85f, p2)
        }

        // core with warm tint (not pure black)
        p1.shader = RadialGradient(cx - coreR * 0.1f, cy - coreR * 0.1f, coreR, 0xFF3a2218.toInt(), 0xFF1a0e08.toInt(), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, coreR, p1)
        // core border
        p2.strokeWidth = outer * 0.007f
        p2.color = if (isDark) argb(0.55f, 255, 120, 40) else argb(1f, 140, 35, 0)
        canvas.drawCircle(cx, cy, coreR, p2)

        val coreA = if (fill > 0.1f) (if (isDark) 0.45f else 0.80f) * fill * (0.7f + 0.3f * sin(time * 2.5f).toFloat()) else if (isDark) 0.65f + 0.15f * sin(time).toFloat() else 0.90f + 0.10f * sin(time).toFloat()
        p1.shader = RadialGradient(cx, cy, coreR * 0.9f, argb(coreA, if (isDark) 255 else 180, if (isDark) 130 else 45, if (isDark) 50 else 0), argb(0f, 0, 0, 0), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, coreR * 0.9f, p1); p1.shader = null

        // shockwave
        if (boom > 0f) {
            p3.strokeWidth = outer * 0.03f * boom; p3.color = argb(boom, 255, 150, 80)
            canvas.drawCircle(cx, cy, coreR + (1 - boom) * outer * 0.5f, p3)
        }

        drawPowerIcon(canvas, cx, cy, coreR,
            if (fill > 0.4f) argb(0.9f + 0.1f * sin(time * 3f).toFloat(), 255, 200, 160) else if (isDark) argb(1f, 255, 200, 130) else argb(1f, 160, 55, 0))
    }

    // ==================== AETHER: DNA HELIX ====================
    private fun drawAether(canvas: Canvas, cx: Float, cy: Float, outer: Float) {
        val R = outer * 0.78f
        val coreR = outer * 0.22f
        val speed = when (state) { State.CONNECTING -> 3f; State.ON -> 1.2f; else -> 0.3f }

        // outer halo
        if (fill > 0.1f) {
            p2.strokeWidth = outer * 0.06f
            p2.color = argb(0.05f * fill + 0.03f * sin(time * 1.5f).toFloat() * fill, 255, 100, 40)
            canvas.drawCircle(cx, cy, R + outer * 0.05f, p2)
        }

        // DNA double helix
        val steps = 50
        val helixR = R
        for (strand in 0 until 2) {
            val offset = strand * PI.toFloat()
            data class Pt(val x: Float, val y: Float, val depth: Float)
            val pts = ArrayList<Pt>()
            for (i in 0..steps) {
                val frac = i / steps.toFloat()
                val angle = frac * 4 * PI.toFloat() + time * speed + offset
                val z = cos(angle)
                val orbA = frac * 2 * PI.toFloat() + time * speed * 0.5f
                val x = cx + cos(orbA) * helixR * 0.6f + z * helixR * 0.35f * cos(orbA + PI.toFloat() / 2)
                val y = cy + sin(orbA) * helixR * 0.6f + z * helixR * 0.35f * sin(orbA + PI.toFloat() / 2)
                pts.add(Pt(x, y, (z + 1f) / 2f))
            }
            // strand lines
            for (i in 1 until pts.size) {
                val p = pts[i - 1]; val q = pts[i]; val d = (p.depth + q.depth) / 2f
                val alpha = if (state == State.OFF) (if (isDark) 0.60f + d * 0.35f else 1f) else (if (isDark) (0.2f + d * 0.6f) * fill else (0.6f + d * 0.4f) * fill)
                val gg = if (strand == 0) (60 + d * 60).toInt() else (120 + d * 50).toInt()
                p2.strokeWidth = outer * (0.007f + d * 0.018f)
                p2.color = if (isDark) argb(alpha, 255, gg, (20 + d * 20).toInt()) else argb(alpha, 180, (gg * 0.5f).toInt(), 0)
                canvas.drawLine(p.x, p.y, q.x, q.y, p2)
            }
            // nodes
            p1.shader = null
            for (i in pts.indices step 3) {
                val pt = pts[i]
                val a2 = if (state == State.OFF) (if (isDark) 0.45f else 0.90f) else (if (isDark) (0.3f + pt.depth * 0.7f) * fill else (0.7f + pt.depth * 0.3f) * fill)
                val sz = outer * (0.015f + pt.depth * 0.025f)
                p1.color = if (isDark) (if (strand == 0) argb(a2, 255, 80, 30) else argb(a2, 255, 150, 50)) else (if (strand == 0) argb(a2, 170, 40, 0) else argb(a2, 180, 70, 0))
                canvas.drawCircle(pt.x, pt.y, if (state == State.OFF) sz * 0.7f else sz * fill + sz * 0.3f, p1)
                if ((state == State.OFF && pt.depth > 0.5f) || (fill > 0.3f && pt.depth > 0.5f)) {
                    p1.color = argb(if (state == State.OFF) 0.20f else 0.3f * fill * pt.depth, 255, 220, 180)
                    canvas.drawCircle(pt.x, pt.y, sz * 0.35f, p1)
                }
            }
            // bridges
            if (strand == 0) {
                for (i in 0..steps step 4) {
                    val frac = i / steps.toFloat()
                    val a1 = frac * 4 * PI.toFloat() + time * speed; val a2 = a1 + PI.toFloat()
                    val z1 = cos(a1); val z2 = cos(a2)
                    val orbA = frac * 2 * PI.toFloat() + time * speed * 0.5f
                    val x1 = cx + cos(orbA) * helixR * 0.6f + z1 * helixR * 0.35f * cos(orbA + PI.toFloat() / 2)
                    val y1 = cy + sin(orbA) * helixR * 0.6f + z1 * helixR * 0.35f * sin(orbA + PI.toFloat() / 2)
                    val x2 = cx + cos(orbA) * helixR * 0.6f + z2 * helixR * 0.35f * cos(orbA + PI.toFloat() / 2)
                    val y2 = cy + sin(orbA) * helixR * 0.6f + z2 * helixR * 0.35f * sin(orbA + PI.toFloat() / 2)
                    val dA = ((z1 + 1f) / 2f + (z2 + 1f) / 2f) / 2f
                    p2.strokeWidth = outer * 0.005f
                    p2.color = argb((if (state == State.OFF) 0.15f else 0.2f * fill) * dA, 255, 120, 50)
                    canvas.drawLine(x1, y1, x2, y2, p2)
                }
            }
        }

        // energy particles with trails
        p1.shader = null
        for (ep in dnaParticles) {
            val ex = cx + cos(ep.a0 + time * ep.sp) * ep.r * outer
            val ey = cy + sin(ep.a0 + time * ep.sp) * ep.r * outer
            p1.color = argb(if (state == State.OFF) (if (isDark) 0.65f else 1f) else (if (isDark) 0.4f * fill else 0.85f * fill), if (isDark) 255 else 170, if (isDark) 200 else 50, if (isDark) 90 else 0)
            canvas.drawCircle(ex, ey, outer * (if (state == State.OFF) 0.009f else 0.01f), p1)
            if (fill > 0.15f) {
                for (j in 1..4) {
                    val tx = cx + cos(ep.a0 + time * ep.sp - j * 0.08f) * ep.r * outer
                    val ty = cy + sin(ep.a0 + time * ep.sp - j * 0.08f) * ep.r * outer
                    p1.color = argb(0.1f * fill * (1f - j / 5f), 255, 160, 60)
                    canvas.drawCircle(tx, ty, outer * 0.006f, p1)
                }
            }
        }

        // core glow
        val coreAlpha = if (fill > 0.1f) 0.3f * fill * (0.7f + 0.3f * sin(time * 2f).toFloat()) else if (isDark) 0.30f + 0.10f * sin(time * 1.2f).toFloat() else 0.45f + 0.12f * sin(time * 1.2f).toFloat()
        p1.shader = RadialGradient(cx, cy, coreR * 1.3f, argb(coreAlpha, 255, 80, 30), argb(0f, 0, 0, 0), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, coreR * 1.3f, p1)

        // core
        p1.shader = RadialGradient(cx - coreR * 0.1f, cy - coreR * 0.1f, coreR, 0xFF3a2218.toInt(), 0xFF180e08.toInt(), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, coreR, p1)
        // core border
        p2.strokeWidth = outer * 0.007f
        p2.color = if (isDark) argb(0.55f, 255, 130, 50) else argb(1f, 140, 35, 0)
        canvas.drawCircle(cx, cy, coreR, p2)
        p1.shader = RadialGradient(cx, cy, coreR * 0.9f,
            argb(if (fill > 0.1f) (if (isDark) 0.4f else 0.80f) * fill * (0.7f + 0.3f * sin(time * 2.5f).toFloat()) else if (isDark) 0.60f + 0.15f * sin(time).toFloat() else 0.90f + 0.10f * sin(time).toFloat(), if (isDark) 255 else 170, if (isDark) 150 else 45, if (isDark) 60 else 0),
            argb(0f, 0, 0, 0), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, coreR * 0.9f, p1); p1.shader = null

        // shockwave
        if (boom > 0f) {
            p3.strokeWidth = outer * 0.03f * boom; p3.color = argb(boom, 255, 150, 80)
            canvas.drawCircle(cx, cy, coreR + (1 - boom) * outer * 0.5f, p3)
        }

        drawPowerIcon(canvas, cx, cy, coreR,
            if (fill > 0.4f) argb(0.9f + 0.1f * sin(time * 3f).toFloat(), 255, 210, 170) else if (isDark) argb(1f, 255, 210, 140) else argb(1f, 170, 60, 0))
    }

    // ==================== FIREFOX: TRAILING PARTICLES ====================
    private fun drawFirefox(canvas: Canvas, cx: Float, cy: Float, outer: Float) {
        val coreR = outer * 0.25f

        // nebula clouds
        for (i in 0 until 4) {
            val a = time * 0.3f + i * PI.toFloat() / 2f
            val nx = cx + cos(a) * outer * 0.35f; val ny = cy + sin(a) * outer * 0.35f
            val nAlpha = if (state == State.OFF) 0.07f + 0.03f * sin(time + i).toFloat() else 0.06f * fill * (0.5f + 0.5f * sin(time + i).toFloat())
            p1.shader = RadialGradient(nx, ny, outer * 0.4f, argb(nAlpha, 255, 60, 20), argb(0f, 0, 0, 0), Shader.TileMode.CLAMP)
            canvas.drawCircle(nx, ny, outer * 0.4f, p1)
        }

        // update & draw trailing particles
        p1.shader = null
        for (tp in fxParticles) {
            if (fill > 0.05f) {
                tp.update(cx, cy, outer)
            } else {
                // idle: slow drift
                tp.a += tp.sp * 0.004f
                tp.trail.clear()
                tp.trail.add(floatArrayOf(cx + cos(tp.a) * tp.r * outer, cy + sin(tp.a) * tp.r * outer))
            }

            // draw trail
            for (j in 1 until tp.trail.size) {
                val alpha = if (state == State.OFF) (if (isDark) 0.25f else 0.80f) else (1f - j.toFloat() / tp.maxTrail) * (if (isDark) 0.5f else 0.90f) * fill
                p2.strokeWidth = outer * tp.sz * (1f - j.toFloat() / tp.maxTrail) * (if (state == State.OFF) 0.7f else fill) + outer * 0.003f
                p2.color = if (isDark) argb(alpha, 255, (80 + j * 5).coerceAtMost(255), (20 + j * 3).coerceAtMost(255)) else argb(alpha, 170, (40 + j * 3).coerceAtMost(255), 0)
                canvas.drawLine(tp.trail[j - 1][0], tp.trail[j - 1][1], tp.trail[j][0], tp.trail[j][1], p2)
            }

            // head
            if (tp.trail.isNotEmpty()) {
                val h = tp.trail[0]
                val ha = if (state == State.OFF) (if (isDark) 0.50f else 1f) else (if (isDark) 0.7f else 1f) * fill
                p1.color = if (isDark) argb(ha, 255, 100, 30) else argb(ha, 170, 45, 0)
                val sz = outer * tp.sz * (if (state == State.OFF) 0.7f else fill) + outer * 0.005f
                canvas.drawCircle(h[0], h[1], sz, p1)
                if ((state == State.OFF && tp.sz > 0.015f) || fill > 0.4f) {
                    p1.color = argb(if (state == State.OFF) (if (isDark) 0.55f else 1f) else (if (isDark) 0.3f else 0.80f) * fill, if (isDark) 255 else 140, if (isDark) 220 else 55, if (isDark) 150 else 0)
                    canvas.drawCircle(h[0], h[1], sz * 0.4f, p1)
                }
            }
        }

        // connecting lines between nearby particles
        if (fill > 0.3f) {
            for (i in fxParticles.indices) {
                val t1 = fxParticles[i].trail.firstOrNull() ?: continue
                for (j in i + 1 until fxParticles.size) {
                    val t2 = fxParticles[j].trail.firstOrNull() ?: continue
                    val dx = t1[0] - t2[0]; val dy = t1[1] - t2[1]
                    val dist = sqrt(dx * dx + dy * dy)
                    val threshold = outer * 0.4f
                    if (dist < threshold) {
                        p2.strokeWidth = outer * 0.003f
                        p2.color = if (isDark) argb(0.1f * (1f - dist / threshold) * fill, 255, 100, 40) else argb(0.45f * (1f - dist / threshold) * fill, 150, 45, 0)
                        canvas.drawLine(t1[0], t1[1], t2[0], t2[1], p2)
                    }
                }
            }
        }

        // outer ring
        p2.strokeWidth = outer * (if (state == State.OFF) 0.015f else 0.02f)
        p2.color = if (state == State.OFF) (if (isDark) argb(0.70f + 0.15f * sin(time * 0.8f).toFloat(), 255, 130, 55) else argb(1f, 130, 30, 0))
                   else (if (isDark) argb(0.15f * fill + 0.08f * sin(time * 2f).toFloat() * fill, 255, 70, 20) else argb(0.70f * fill, 150, 40, 0))
        canvas.drawCircle(cx, cy, outer * 0.82f, p2)

        // core with warm tint
        p1.shader = RadialGradient(cx, cy, coreR,
            argb(1f, 70, 22, 10), argb(0.95f, 30, 10, 5), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, coreR, p1)
        // core border
        p2.strokeWidth = outer * 0.007f
        p2.color = if (isDark) argb(0.55f, 255, 120, 40) else argb(1f, 140, 35, 0)
        canvas.drawCircle(cx, cy, coreR, p2)

        val coreA = if (fill > 0.1f) (if (isDark) 0.45f else 0.80f) * fill * (0.7f + 0.3f * sin(time * 2.5f).toFloat()) else if (isDark) 0.65f + 0.15f * sin(time).toFloat() else 0.90f + 0.10f * sin(time).toFloat()
        p1.shader = RadialGradient(cx, cy, coreR * 0.9f, argb(coreA, if (isDark) 255 else 170, if (isDark) 130 else 45, if (isDark) 50 else 0), argb(0f, 0, 0, 0), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, coreR * 0.9f, p1); p1.shader = null

        // shockwave
        if (boom > 0f) {
            p3.strokeWidth = outer * 0.03f * boom; p3.color = argb(boom, 255, 130, 60)
            canvas.drawCircle(cx, cy, coreR + (1 - boom) * outer * 0.5f, p3)
        }

        drawPowerIcon(canvas, cx, cy, coreR,
            if (fill > 0.4f) argb(0.9f + 0.1f * sin(time * 3f).toFloat(), 255, 210, 160) else if (isDark) argb(1f, 255, 210, 130) else argb(1f, 170, 60, 0))
    }
}
