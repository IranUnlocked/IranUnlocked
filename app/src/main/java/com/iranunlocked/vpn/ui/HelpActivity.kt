package com.iranunlocked.vpn.ui

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.iranunlocked.vpn.R

/** A simple, scrollable guide that explains the whole app, section by section. */
class HelpActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density
        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding((12 * d).toInt(), (4 * d).toInt(), (12 * d).toInt(), (20 * d).toInt())
        scroll.addView(col)

        val intro = TextView(this)
        intro.setText(R.string.help_intro)
        intro.textSize = 13f
        intro.typeface = Ui.regular(this)
        intro.setTextColor(getColor(R.color.text_secondary))
        intro.setPadding((10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt(), (6 * d).toInt())
        col.addView(intro)

        val topics = listOf(
            R.string.help_t_engines to R.string.help_b_engines,
            R.string.help_t_activation to R.string.help_b_activation,
            R.string.help_t_servers to R.string.help_b_servers,
            R.string.help_t_add to R.string.help_b_add,
            R.string.help_t_subs to R.string.help_b_subs,
            R.string.help_t_proxy to R.string.help_b_proxy,
            R.string.help_t_settings to R.string.help_b_settings,
            R.string.help_t_psiphon to R.string.help_b_psiphon,
            R.string.help_t_aether to R.string.help_b_aether,
            R.string.help_t_firefox to R.string.help_b_firefox,
            R.string.help_t_anticensorship to R.string.help_b_anticensorship,
            R.string.help_t_update to R.string.help_b_update,
        )
        for ((t, b) in topics) col.addView(card(t, b))

        setContentView(screen(R.string.help_title, scroll))
    }

    private fun card(titleRes: Int, bodyRes: Int): View {
        val d = resources.displayMetrics.density
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setBackgroundResource(R.drawable.bg_card)
        box.setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (14 * d).toInt())
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.setMargins((8 * d).toInt(), (6 * d).toInt(), (8 * d).toInt(), (6 * d).toInt())
        box.layoutParams = lp

        val title = TextView(this)
        title.setText(titleRes)
        title.textSize = 15f
        title.typeface = Ui.bold(this)
        title.setTextColor(getColor(R.color.primary))
        box.addView(title)

        val body = TextView(this)
        body.setText(bodyRes)
        body.textSize = 13f
        body.typeface = Ui.regular(this)
        body.setTextColor(getColor(R.color.text))
        body.setLineSpacing(4 * d, 1f)
        body.setPadding(0, (6 * d).toInt(), 0, 0)
        box.addView(body)
        return box
    }
}
