package com.iranunlocked.vpn.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import com.iranunlocked.vpn.R
import kotlin.math.min
import kotlin.math.sin

/** Turns cumulative byte counters into a per-second speed, one sample about every second. */
class SpeedMeter {
    private class Sample(val at: Long, val rx: Long, val tx: Long)
    private val window = ArrayDeque<Sample>()

    fun reset() { window.clear() }

    /** Returns (down, up) in bytes/s when a new sample was taken, or null if it is not time yet. */
    fun sample(now: Long, rx: Long, tx: Long): Pair<Long, Long>? {
        val last = window.lastOrNull()
        if (last != null) {
            if (now - last.at < 900) return null
            // counters restarted, or the screen was away: a delta over that gap is not a speed
            if (now - last.at > 4000 || rx < last.rx || tx < last.tx) window.clear()
        }
        window.addLast(Sample(now, rx, tx))
        while (window.size > 3) window.removeFirst()   // ~2 s window smooths timer jitter
        val first = window.first()
        val ms = now - first.at
        if (ms <= 0) return 0L to 0L
        return ((rx - first.rx) * 1000 / ms) to ((tx - first.tx) * 1000 / ms)
    }
}

/** Live speed chart: download bars grow up from the middle line, upload bars grow down. */
class MirrorBarsView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val n = 32
    private val down = FloatArray(n)   // oldest first
    private val up = FloatArray(n)
    private var maxDown = FLOOR
    private var maxUp = FLOOR
    private var pushedAt = 0L
    private var idle = true
    private val downColor = ctx.getColor(R.color.download)
    private val upColor = ctx.getColor(R.color.upload)

    /** Adds one sample (bytes per second). */
    fun push(rxPerSec: Long, txPerSec: Long) {
        System.arraycopy(down, 1, down, 0, n - 1)
        System.arraycopy(up, 1, up, 0, n - 1)
        down[n - 1] = rxPerSec.toFloat()
        up[n - 1] = txPerSec.toFloat()
        pushedAt = SystemClock.uptimeMillis()
        idle = false
        invalidate()
    }

    fun clear() {
        if (idle) return
        idle = true
        down.fill(0f); up.fill(0f)
        maxDown = FLOOR; maxUp = FLOOR
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        // each direction has its own scale, so a small upload stays visible beside a big download
        maxDown += (down.max().coerceAtLeast(FLOOR) - maxDown) * 0.12f
        maxUp += (up.max().coerceAtLeast(FLOOR) - maxUp) * 0.12f

        val slot = w / (n - 1)
        val bw = slot * 0.62f
        val r = min(bw / 2f, 2f * d)
        val mid = h * 0.54f
        val gap = 1f * d
        val minH = 1.5f * d
        val t = if (idle) 1f else ((SystemClock.uptimeMillis() - pushedAt) / 1000f).coerceIn(0f, 1f)
        canvas.save()
        canvas.clipRect(0f, 0f, w, h)
        for (i in 0 until n) {
            val x = (i - t) * slot + (slot - bw) / 2f
            val alpha = if (idle) 90 else (90 + 165 * i / (n - 1))
            val dh = ((mid - gap) * (down[i] / maxDown).coerceIn(0f, 1f)).coerceAtLeast(minH)
            val uh = ((h - mid - gap) * (up[i] / maxUp).coerceIn(0f, 1f)).coerceAtLeast(minH)
            paint.color = downColor; paint.alpha = alpha
            canvas.drawRoundRect(x, mid - gap - dh, x + bw, mid - gap, r, r, paint)
            paint.color = upColor; paint.alpha = alpha
            canvas.drawRoundRect(x, mid + gap, x + bw, mid + gap + uh, r, r, paint)
        }
        canvas.restore()
        if (!idle && t < 1f) postInvalidateOnAnimation()
    }

    private companion object {
        /** Full scale is never below 32 KB/s, so background chatter does not look like heavy use. */
        const val FLOOR = 32f * 1024f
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
