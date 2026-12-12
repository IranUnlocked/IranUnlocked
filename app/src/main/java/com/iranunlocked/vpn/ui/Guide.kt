package com.iranunlocked.vpn.ui

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.data.Store

/**
 * One-time first-run guide: a dimmed overlay that spotlights a button and explains it, step by step.
 * Shown once per screen key while the "show guide" setting is on; reset re-enables all of them.
 */
object Guide {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("guide", Context.MODE_PRIVATE)
    private fun seen(ctx: Context, key: String) = prefs(ctx).getBoolean(key, false)
    private fun markSeen(ctx: Context, key: String) = prefs(ctx).edit().putBoolean(key, true).apply()

    fun reset(ctx: Context) = prefs(ctx).edit().clear().apply()

    class Step(val target: View?, val text: String)

    /** Shows the guide for [key] once. Call after the screen's views are laid out. */
    fun showOnce(activity: Activity, key: String, steps: List<Step>) {
        if (!Store.get(activity).showGuide || seen(activity, key)) return
        val usable = steps.filter { it.text.isNotBlank() }
        if (usable.isEmpty()) return
        val content = activity.findViewById<FrameLayout>(android.R.id.content)
        content.post {
            if (activity.isFinishing) return@post
            markSeen(activity, key)
            content.addView(Overlay(activity, usable), FrameLayout.LayoutParams(-1, -1))
        }
    }

    private class Overlay(private val act: Activity, private val steps: List<Step>) : FrameLayout(act) {
        private var index = 0
        private val scrim = Paint().apply { color = 0xCC000000.toInt() }
        private val clear = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR); isAntiAlias = true }
        private val ring = Paint().apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = Ui.dp(act, 2f).toFloat(); isAntiAlias = true }
        private val hole = RectF()
        private var hasHole = false
        private lateinit var card: LinearLayout
        private lateinit var caption: TextView
        private lateinit var button: TextView

        init {
            setWillNotDraw(false)
            setLayerType(LAYER_TYPE_SOFTWARE, null)
            isClickable = true

            card = LinearLayout(act)
            card.orientation = LinearLayout.VERTICAL
            card.setBackgroundResource(R.drawable.bg_card)
            val p = Ui.dp(act, 16f)
            card.setPadding(p, p, p, p)
            caption = TextView(act)
            caption.textSize = 14f
            caption.typeface = Ui.regular(act)
            caption.setTextColor(act.getColor(R.color.text))
            card.addView(caption)
            button = TextView(act)
            button.textSize = 14f
            button.typeface = Ui.bold(act)
            button.setTextColor(act.getColor(R.color.primary))
            button.gravity = Gravity.END
            button.setPadding(0, Ui.dp(act, 12f), 0, 0)
            card.addView(button)
            val lp = LayoutParams(-1, -2, Gravity.BOTTOM)
            val m = Ui.dp(act, 20f)
            lp.setMargins(m, m, m, Ui.dp(act, 40f))
            addView(card, lp)

            setOnClickListener { next() }
            button.setOnClickListener { next() }
            render()
        }

        private fun next() {
            index++
            if (index >= steps.size) { (parent as? FrameLayout)?.removeView(this); return }
            render()
        }

        private fun render() {
            val step = steps[index]
            caption.text = step.text
            button.setText(if (index == steps.size - 1) R.string.guide_got_it else android.R.string.ok)
            val t = step.target
            if (t != null && t.width > 0) {
                val loc = IntArray(2); t.getLocationInWindow(loc)
                val my = IntArray(2); getLocationInWindow(my)
                val pad = Ui.dp(act, 8f)
                hole.set(
                    (loc[0] - my[0] - pad).toFloat(),
                    (loc[1] - my[1] - pad).toFloat(),
                    (loc[0] - my[0] + t.width + pad).toFloat(),
                    (loc[1] - my[1] + t.height + pad).toFloat()
                )
                hasHole = true
                // place the card on the opposite side of the hole
                val below = hole.bottom < height / 2
                val lp = card.layoutParams as LayoutParams
                lp.gravity = if (below) Gravity.BOTTOM else Gravity.TOP
                card.layoutParams = lp
            } else hasHole = false
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrim)
            if (hasHole) {
                val r = Ui.dp(act, 12f).toFloat()
                canvas.drawRoundRect(hole, r, r, clear)
                canvas.drawRoundRect(hole, r, r, ring)
            }
        }
    }
}
