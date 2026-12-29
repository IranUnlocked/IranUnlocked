package com.iranunlocked.vpn.ui

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.iranunlocked.vpn.R

/**
 * Shared theme-aware UI helpers for all Firefox sub-activities.
 * Reads colors from values/colors.xml (light) and values-night/colors.xml (dark).
 */
object FirefoxTheme {

    fun isDark(ctx: Context): Boolean {
        val mode = ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return mode == Configuration.UI_MODE_NIGHT_YES
    }

    /** Apply dark/light system bars to match the theme */
    fun applySystemBars(activity: Activity) {
        activity.window.statusBarColor = bgColor(activity)
        activity.window.navigationBarColor = bgColor(activity)
        if (!isDark(activity)) {
            @Suppress("DEPRECATION")
            activity.window.decorView.systemUiVisibility =
                activity.window.decorView.systemUiVisibility or
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
    }

    fun bgColor(ctx: Context) = ctx.getColor(R.color.bg)
    fun cardColor(ctx: Context) = ctx.getColor(R.color.card)
    fun cardBorder(ctx: Context) = ctx.getColor(R.color.card_border)
    fun textColor(ctx: Context) = ctx.getColor(R.color.text)
    fun textSecondary(ctx: Context) = ctx.getColor(R.color.text_secondary)
    fun dividerColor(ctx: Context) = ctx.getColor(R.color.divider)
    fun chipOff(ctx: Context) = ctx.getColor(R.color.chip_off)
    fun primaryColor(ctx: Context) = ctx.getColor(R.color.primary)

    fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    fun card(ctx: Context): LinearLayout {
        val dark = isDark(ctx)
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(cardColor(ctx))
                cornerRadius = dp(ctx, 12).toFloat()
                if (!dark) setStroke(1, cardBorder(ctx))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(ctx, 8) }
        }
    }

    fun thinDivider(ctx: Context): View {
        return View(ctx).apply {
            setBackgroundColor(dividerColor(ctx))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1
            ).apply { marginStart = dp(ctx, 16); marginEnd = dp(ctx, 16) }
        }
    }

    fun sectionHeader(ctx: Context, text: String): TextView {
        return TextView(ctx).apply {
            this.text = text; textSize = 13f
            setTextColor(textSecondary(ctx))
            setPadding(dp(ctx, 16), dp(ctx, 14), dp(ctx, 16), dp(ctx, 4))
        }
    }

    fun topBar(activity: Activity, title: String): RelativeLayout {
        val ctx = activity as Context
        val bar = RelativeLayout(ctx).apply {
            setPadding(dp(ctx, 4), dp(ctx, 8), dp(ctx, 4), dp(ctx, 8))
        }
        val backBtn = ImageButton(ctx).apply {
            setImageResource(R.drawable.ic_back)
            setColorFilter(textColor(ctx))
            setBackgroundColor(0)
            setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8))
            setOnClickListener { activity.finish() }
        }
        bar.addView(backBtn, RelativeLayout.LayoutParams(
            RelativeLayout.LayoutParams.WRAP_CONTENT,
            RelativeLayout.LayoutParams.WRAP_CONTENT
        ).apply { addRule(RelativeLayout.ALIGN_PARENT_START); addRule(RelativeLayout.CENTER_VERTICAL) })
        bar.addView(TextView(ctx).apply {
            text = title; textSize = 18f
            setTextColor(textColor(ctx))
            gravity = Gravity.CENTER
        }, RelativeLayout.LayoutParams(
            RelativeLayout.LayoutParams.WRAP_CONTENT,
            RelativeLayout.LayoutParams.WRAP_CONTENT
        ).apply { addRule(RelativeLayout.CENTER_IN_PARENT) })
        return bar
    }

    fun actionRow(ctx: Context, icon: String, title: String, subtitle: String, onClick: () -> Unit): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 14), dp(ctx, 14), dp(ctx, 14), dp(ctx, 14))
            setOnClickListener { onClick() }
        }
        row.addView(TextView(ctx).apply {
            text = icon; textSize = 20f
            layoutParams = LinearLayout.LayoutParams(dp(ctx, 32), dp(ctx, 32)).apply { marginEnd = dp(ctx, 12) }
            gravity = Gravity.CENTER
        })
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(ctx).apply { text = title; textSize = 14f; setTextColor(textColor(ctx)) })
        col.addView(TextView(ctx).apply { text = subtitle; textSize = 12f; setTextColor(textSecondary(ctx)) })
        row.addView(col)
        row.addView(TextView(ctx).apply {
            text = "›"; textSize = 20f; setTextColor(textSecondary(ctx))
        })
        return row
    }

    fun switchRow(ctx: Context, label: String, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10))
        }
        row.addView(TextView(ctx).apply {
            text = label; textSize = 14f; setTextColor(textColor(ctx))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(Switch(ctx).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, v -> onChange(v) }
        })
        return row
    }

    fun settingRowSpinner(ctx: Context, label: String, items: List<Pair<String, String>>,
                          selected: Int, onChange: (Int) -> Unit): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 14), dp(ctx, 8), dp(ctx, 14), dp(ctx, 8))
        }
        row.addView(TextView(ctx).apply {
            text = label; textSize = 14f; setTextColor(textColor(ctx))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val sp = Spinner(ctx)
        sp.adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, items.map { it.first })
        sp.setSelection(selected)
        sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = onChange(pos)
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        row.addView(sp, LinearLayout.LayoutParams(dp(ctx, 140), LinearLayout.LayoutParams.WRAP_CONTENT))
        return row
    }

    fun settingRowInput(ctx: Context, label: String, value: String, hint: String): Pair<View, EditText> {
        val dark = isDark(ctx)
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 14), dp(ctx, 8), dp(ctx, 14), dp(ctx, 8))
        }
        row.addView(TextView(ctx).apply {
            text = label; textSize = 14f; setTextColor(textColor(ctx))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.4f)
        })
        val et = EditText(ctx).apply {
            setText(value); setHint(hint); textSize = 13f
            setTextColor(textColor(ctx))
            setHintTextColor(textSecondary(ctx))
            background = GradientDrawable().apply {
                setColor(chipOff(ctx))
                cornerRadius = dp(ctx, 6).toFloat()
                if (!dark) setStroke(1, cardBorder(ctx))
            }
            setPadding(dp(ctx, 8), dp(ctx, 6), dp(ctx, 8), dp(ctx, 6))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.6f)
        }
        row.addView(et)
        return row to et
    }

    fun primaryButton(ctx: Context, text: String, onClick: () -> Unit): TextView {
        return TextView(ctx).apply {
            this.text = text; textSize = 15f
            setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setPadding(0, dp(ctx, 14), 0, dp(ctx, 14))
            background = GradientDrawable().apply {
                setColor(primaryColor(ctx))
                cornerRadius = dp(ctx, 12).toFloat()
            }
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
    }

    fun emptyText(ctx: Context, text: String): TextView {
        return TextView(ctx).apply {
            this.text = text; textSize = 13f
            setTextColor(textSecondary(ctx))
            setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12))
            gravity = Gravity.CENTER
        }
    }

    /** Create the standard root layout */
    fun rootLayout(ctx: Context): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor(ctx))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
    }

    /** Create the standard scroll container */
    fun scrollContainer(ctx: Context): Pair<ScrollView, LinearLayout> {
        val scroll = ScrollView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 12), dp(ctx, 4), dp(ctx, 12), dp(ctx, 80))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        scroll.addView(container)
        return scroll to container
    }
}
