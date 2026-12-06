package com.iranunlocked.vpn.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.sin

/** A cell that fills with "water" from the bottom; the level eases toward a target and the surface waves. */
class WaterView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var level = 0f
    private var target = 0f
    private var phase = 0f
    private var attached = false
    var waterColor = 0xFF2E7DD1.toInt()

    /** level in 0..1 */
    fun setLevel(l: Float) { target = l.coerceIn(0f, 1f) }
    fun setWater(c: Int) { waterColor = c }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); attached = true; postInvalidateOnAnimation() }
    override fun onDetachedFromWindow() { attached = false; super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        level += (target - level) * 0.08f
        phase += 0.09f
        val surfaceY = h * (1f - level)
        val amp = 3f * d
        path.reset()
        path.moveTo(0f, surfaceY)
        var x = 0f
        while (x <= w) {
            val y = surfaceY + amp * sin((x / w) * 2.0 * 2 * PI + phase).toFloat()
            path.lineTo(x, y); x += 6f * d
        }
        path.lineTo(w, h); path.lineTo(0f, h); path.close()
        paint.color = (waterColor and 0x00FFFFFF) or 0x55000000.toInt()
        canvas.drawPath(path, paint)
        // brighter surface ripple line
        paint.color = (waterColor and 0x00FFFFFF) or 0xAA000000.toInt()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f * d
        path.reset()
        x = 0f; path.moveTo(0f, surfaceY)
        while (x <= w) {
            val y = surfaceY + amp * sin((x / w) * 2.0 * 2 * PI + phase).toFloat()
            path.lineTo(x, y); x += 6f * d
        }
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.FILL
        if (attached) postInvalidateOnAnimation()
    }
}

/** A small equalizer-style bar chart; bar height envelope and color follow the ping. */
class BarsView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var phase = 0f
    private var envelope = 0.2f
    private var attached = false
    private var color = 0xFF1D9E75.toInt()

    fun setPing(ms: Long) {
        envelope = if (ms <= 0) 0.18f else (ms / 1500f).coerceIn(0.18f, 1f)
        color = when {
            ms <= 0 -> 0xFF888780.toInt()
            ms < 400 -> 0xFF1D9E75.toInt()
            ms < 1000 -> 0xFFEF9F27.toInt()
            else -> 0xFFE24B4A.toInt()
        }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); attached = true; postInvalidateOnAnimation() }
    override fun onDetachedFromWindow() { attached = false; super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        phase += 0.16f
        val n = 5
        val gap = 3f * d
        val bw = (width - gap * (n - 1)) / n
        val h = height.toFloat()
        paint.color = color
        val r = 2f * d
        for (i in 0 until n) {
            val a = 0.5f + 0.5f * sin((phase + i * 0.9f).toDouble()).toFloat()
            val bh = (h * envelope * (0.45f + 0.55f * a)).coerceAtLeast(2f * d)
            val left = i * (bw + gap)
            canvas.drawRoundRect(left, h - bh, left + bw, h, r, r, paint)
        }
        if (attached) postInvalidateOnAnimation()
    }
}
