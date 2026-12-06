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

/** Big round connect button with an animated wave that rises while connecting and fills when connected. */
class ConnectButton @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    enum class State { OFF, CONNECTING, ON }

    var state: State = State.OFF
        set(v) {
            field = v
            targetLevel = when (v) { State.OFF -> 0.2f; State.CONNECTING -> 0.55f; State.ON -> 1.08f }
            invalidate()
        }

    private var level = 0.2f
    private var targetLevel = 0.2f
    private var phase = 0f
    private var pressScale = 1f
    private val density = resources.displayMetrics.density

    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wave1 = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wave2 = Paint(Paint.ANTI_ALIAS_FLAG)
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.WHITE
    }
    private val clip = Path()
    private val path = Path()
    private val arc = RectF()

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2600
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            val speed = if (state == State.CONNECTING) 3f else 1f
            phase = (phase + 0.012f * speed) % 1f
            level += (targetLevel - level) * 0.05f
            if (state == State.CONNECTING) {
                // gentle breathing while waiting
                level = targetLevel + 0.06f * sin(phase * 2 * PI).toFloat()
            }
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pressScale = 0.96f; invalidate() }
            MotionEvent.ACTION_UP -> { pressScale = 1f; invalidate(); performClick() }
            MotionEvent.ACTION_CANCEL -> { pressScale = 1f; invalidate() }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val outer = min(width, height) / 2f
        val r = outer * 0.80f * pressScale

        // soft halo
        val haloColor = context.getColor(if (state == State.ON) R.color.primary else R.color.halo)
        halo.shader = RadialGradient(cx, cy, outer, intArrayOf(haloColor and 0x55FFFFFF, haloColor and 0x00FFFFFF),
            floatArrayOf(0.75f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, outer, halo)

        // body
        body.shader = LinearGradient(cx - r, cy - r, cx + r, cy + r,
            context.getColor(R.color.button_top), context.getColor(R.color.button_bottom), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r, body)

        // waves clipped to the circle
        clip.reset()
        clip.addCircle(cx, cy, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clip)
        val top = cy + r - (2 * r) * level
        val amp = r * 0.09f
        drawWave(canvas, cx, r, top, amp, phase, wave2, context.getColor(R.color.primary) and 0x77FFFFFF)
        drawWave(canvas, cx, r, top + amp * 0.6f, amp * 1.1f, phase + 0.45f, wave1, context.getColor(R.color.primary))
        canvas.restore()

        border.strokeWidth = density
        border.color = context.getColor(R.color.card_border)
        canvas.drawCircle(cx, cy, r, border)

        // power icon
        val ir = r * 0.26f
        icon.strokeWidth = r * 0.075f
        arc.set(cx - ir, cy - ir, cx + ir, cy + ir)
        canvas.drawArc(arc, -55f, 290f, false, icon)
        canvas.drawLine(cx, cy - ir * 1.25f, cx, cy - ir * 0.25f, icon)
    }

    private fun drawWave(c: Canvas, cx: Float, r: Float, top: Float, amp: Float, ph: Float, p: Paint, color: Int) {
        p.color = color
        path.reset()
        val left = cx - r
        val right = cx + r
        path.moveTo(left, c.height.toFloat())
        var x = left
        val step = r / 20f
        while (x <= right + step) {
            val t = (x - left) / (2 * r)
            val y = top + amp * sin((t * 2 * PI) + ph * 2 * PI).toFloat()
            path.lineTo(x, y)
            x += step
        }
        path.lineTo(right, c.height.toFloat())
        path.close()
        c.drawPath(path, p)
    }
}
