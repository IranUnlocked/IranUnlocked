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
        paint.textSize = 100f
        paint.getTextBounds(emoji, 0, emoji.length, bounds)
        if (bounds.width() > 0 && bounds.height() > 0) {
            val isFlag = emoji != "🌐"
            val scale = if (isFlag) (2 * r) / min(bounds.width(), bounds.height()) * 1.12f
            else (2 * r) * 0.7f / bounds.height()
            paint.textSize = 100f * scale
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
 * Big round connect button with an "energy burst" animation:
 * OFF = slowly rotating dashed ring, CONNECTING = shockwaves + orbiting sparks,
 * ON = a one-time explosion of particles, then a glowing core that keeps emitting rings.
 */
class ConnectButton @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    enum class State { OFF, CONNECTING, ON }

    var state: State = State.OFF
        set(v) {
            if (v == State.ON && field == State.CONNECTING) explode()
            field = v
            invalidate()
        }

    private class Particle(var x: Float, var y: Float, var vx: Float, var vy: Float, var life: Float, val size: Float)

    private val particles = ArrayList<Particle>()
    private val rnd = java.util.Random()
    private var time = 0f
    private var fill = 0f          // 0 = grey core, 1 = fully lit core
    private var flash = 0f         // white flash right after the explosion
    private var pressScale = 1f
    private var lastFrame = 0L
    private val density = resources.displayMetrics.density

    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lit = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val arc = RectF()

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { step() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastFrame = 0L
        animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pressScale = 0.95f; invalidate() }
            MotionEvent.ACTION_UP -> { pressScale = 1f; invalidate(); performClick() }
            MotionEvent.ACTION_CANCEL -> { pressScale = 1f; invalidate() }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private fun explode() {
        val r = min(width, height) / 2f * 0.62f
        val cx = width / 2f
        val cy = height / 2f
        for (i in 0 until 46) {
            val a = rnd.nextFloat() * 2 * PI.toFloat()
            val speed = (0.9f + rnd.nextFloat() * 1.6f) * r
            particles.add(Particle(cx + kotlin.math.cos(a) * r * 0.3f, cy + sin(a) * r * 0.3f,
                kotlin.math.cos(a) * speed, sin(a) * speed, 1f, (1.5f + rnd.nextFloat() * 3f) * density))
        }
        flash = 1f
    }

    private fun step() {
        val now = System.nanoTime()
        val dt = if (lastFrame == 0L) 0.016f else ((now - lastFrame) / 1e9f).coerceIn(0f, 0.05f)
        lastFrame = now
        time += dt
        val target = when (state) { State.ON -> 1f; State.CONNECTING -> 0.35f; State.OFF -> 0f }
        fill += (target - fill) * (dt * 4f).coerceAtMost(1f)
        flash = (flash - dt * 2.2f).coerceAtLeast(0f)

        val it = particles.iterator()
        while (it.hasNext()) {
            val p = it.next()
            p.x += p.vx * dt
            p.y += p.vy * dt
            p.vx *= 0.96f
            p.vy *= 0.96f
            p.life -= dt * 0.9f
            if (p.life <= 0f) it.remove()
        }
        // sparks orbiting while connecting
        if (state == State.CONNECTING && rnd.nextFloat() < 0.5f) {
            val r = min(width, height) / 2f * 0.62f
            val a = rnd.nextFloat() * 2 * PI.toFloat()
            val cx = width / 2f
            val cy = height / 2f
            particles.add(Particle(cx + kotlin.math.cos(a) * r, cy + sin(a) * r,
                -sin(a) * r * 1.4f, kotlin.math.cos(a) * r * 1.4f, 0.6f, (1.2f + rnd.nextFloat() * 1.8f) * density))
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val outer = min(width, height) / 2f
        val r = outer * 0.62f * pressScale
        val primary = context.getColor(R.color.primary)
        val primaryDark = context.getColor(R.color.primary_dark)

        // outer glow (stronger when connected)
        val glowAlpha = (40 + 120 * fill).toInt().coerceIn(0, 255)
        glow.shader = RadialGradient(cx, cy, outer,
            intArrayOf(withAlpha(primary, glowAlpha), withAlpha(primary, 0)),
            floatArrayOf(0.55f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, outer, glow)

        // shockwave rings
        val waves = when (state) { State.CONNECTING -> 3; State.ON -> 2; State.OFF -> 0 }
        val period = if (state == State.CONNECTING) 1.1f else 2.6f
        for (i in 0 until waves) {
            val t = ((time / period) + i.toFloat() / waves) % 1f
            ring.strokeWidth = (3f - 2f * t) * density
            ring.color = withAlpha(primary, ((1f - t) * 200).toInt())
            canvas.drawCircle(cx, cy, r + (outer - r) * t, ring)
        }

        // rotating dashed ring when idle
        if (state == State.OFF) {
            ring.strokeWidth = 2.5f * density
            ring.color = context.getColor(R.color.off)
            arc.set(cx - r * 1.22f, cy - r * 1.22f, cx + r * 1.22f, cy + r * 1.22f)
            val base = (time * 40f) % 360f
            for (k in 0 until 6) canvas.drawArc(arc, base + k * 60f, 34f, false, ring)
        }

        // core body (grey) and lit core (primary) blended by fill
        body.shader = LinearGradient(cx - r, cy - r, cx + r, cy + r,
            context.getColor(R.color.button_top), context.getColor(R.color.button_bottom), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r, body)
        if (fill > 0.01f) {
            lit.shader = RadialGradient(cx, cy - r * 0.3f, r * 1.4f,
                intArrayOf(withAlpha(primary, (255 * fill).toInt()), withAlpha(primaryDark, (255 * fill).toInt())),
                null, Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, r * (0.35f + 0.65f * fill), lit)
        }
        if (flash > 0f) {
            dot.color = withAlpha(0xFFFFFFFF.toInt(), (flash * 180).toInt())
            canvas.drawCircle(cx, cy, r * (1f + (1f - flash) * 0.4f), dot)
        }

        // particles
        for (p in particles) {
            dot.color = withAlpha(if (p.size > 3 * density) 0xFFFFFFFF.toInt() else primary, (p.life.coerceIn(0f, 1f) * 255).toInt())
            canvas.drawCircle(p.x, p.y, p.size, dot)
        }

        // power icon
        val ir = r * 0.32f
        icon.strokeWidth = r * 0.085f
        icon.color = if (fill > 0.5f) 0xFFFFFFFF.toInt() else context.getColor(R.color.icon_idle)
        arc.set(cx - ir, cy - ir, cx + ir, cy + ir)
        canvas.drawArc(arc, -55f, 290f, false, icon)
        canvas.drawLine(cx, cy - ir * 1.25f, cx, cy - ir * 0.2f, icon)
    }

    private fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)
}
