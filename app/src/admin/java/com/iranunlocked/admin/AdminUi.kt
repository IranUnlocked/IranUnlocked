package com.iranunlocked.admin

import android.content.Context
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.ui.Ui

/** Small shared view builders for the admin screens, styled like the main app. */
object AdminUi {
    fun scroll(ctx: Context): Pair<ScrollView, LinearLayout> {
        val s = ScrollView(ctx); s.isFillViewport = true
        val col = LinearLayout(ctx); col.orientation = LinearLayout.VERTICAL
        col.setPadding(Ui.dp(ctx, 14f), Ui.dp(ctx, 8f), Ui.dp(ctx, 14f), Ui.dp(ctx, 24f))
        s.addView(col)
        return s to col
    }

    fun label(ctx: Context, text: String): TextView {
        val t = TextView(ctx)
        t.text = text; t.textSize = 12f; t.typeface = Ui.bold(ctx)
        t.setTextColor(ctx.getColor(R.color.text_secondary))
        t.setPadding(Ui.dp(ctx, 6f), Ui.dp(ctx, 12f), Ui.dp(ctx, 6f), Ui.dp(ctx, 4f))
        return t
    }

    fun edit(ctx: Context, hint: String, value: String, multiline: Boolean = false, ltr: Boolean = false): EditText {
        val e = EditText(ctx)
        e.hint = hint
        e.setText(value)
        e.textSize = 14f
        e.setBackgroundResource(R.drawable.bg_card)
        e.setPadding(Ui.dp(ctx, 14f), Ui.dp(ctx, 12f), Ui.dp(ctx, 14f), Ui.dp(ctx, 12f))
        if (multiline) {
            e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            e.minLines = 4; e.gravity = Gravity.TOP
        } else {
            e.setSingleLine()
        }
        if (ltr) e.textDirection = View.TEXT_DIRECTION_LTR
        return e
    }

    fun button(ctx: Context, textRes: Int, onClick: () -> Unit): TextView =
        buttonText(ctx, ctx.getString(textRes), onClick)

    fun buttonText(ctx: Context, text: String, onClick: () -> Unit): TextView {
        val t = TextView(ctx)
        t.text = text; t.textSize = 15f; t.typeface = Ui.bold(ctx)
        t.gravity = Gravity.CENTER
        t.setTextColor(0xFFFFFFFF.toInt())
        t.setBackgroundColor(ctx.getColor(R.color.primary))
        t.setPadding(0, Ui.dp(ctx, 14f), 0, Ui.dp(ctx, 14f))
        val lp = LinearLayout.LayoutParams(-1, -2); lp.setMargins(0, Ui.dp(ctx, 16f), 0, 0)
        t.layoutParams = lp
        t.setOnClickListener { onClick() }
        return t
    }

    fun margin(v: View, ctx: Context, top: Float, bottom: Float) {
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.setMargins(0, Ui.dp(ctx, top), 0, Ui.dp(ctx, bottom))
        v.layoutParams = lp
    }
}
