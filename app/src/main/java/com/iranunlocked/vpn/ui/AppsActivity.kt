package com.iranunlocked.vpn.ui

import android.app.Activity
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.data.Store
import com.iranunlocked.vpn.service.VpnState

class AppsActivity : BaseActivity() {

    private class AppItem(val pkg: String, val label: String, val icon: Drawable?, val system: Boolean)

    private var apps: List<AppItem> = emptyList()
    private var shown: List<AppItem> = emptyList()
    private val selected = HashSet<String>()
    private var query = ""
    private var showSystem = false
    private var density = 1f

    private val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = (convertView as? LinearLayout) ?: makeRow()
            val a = shown[position]
            (row.getChildAt(0) as ImageView).setImageDrawable(a.icon)
            val texts = row.getChildAt(1) as LinearLayout
            (texts.getChildAt(0) as TextView).text = a.label
            (texts.getChildAt(1) as TextView).text = a.pkg
            (row.getChildAt(2) as CheckBox).isChecked = selected.contains(a.pkg)
            return row
        }
    }

    private fun dp(v: Int) = (v * density).toInt()

    private fun makeRow(): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(16), dp(8), dp(16), dp(8))
        val icon = ImageView(this)
        row.addView(icon, LinearLayout.LayoutParams(dp(40), dp(40)))
        val texts = LinearLayout(this)
        texts.orientation = LinearLayout.VERTICAL
        texts.setPadding(dp(12), 0, dp(12), 0)
        val l = TextView(this); l.textSize = 13f; l.setTextColor(getColor(R.color.text)); l.setSingleLine()
        val p = TextView(this); p.textSize = 10f; p.setTextColor(getColor(R.color.text_secondary)); p.setSingleLine()
        l.typeface = Ui.regular(this); p.typeface = Ui.regular(this)
        texts.addView(l); texts.addView(p)
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val cb = CheckBox(this)
        cb.isClickable = false
        cb.isFocusable = false
        row.addView(cb)
        return row
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        density = resources.displayMetrics.density
        selected.addAll(store.perAppList)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL

        val modes = RadioGroup(this)
        modes.setPadding(dp(16), dp(8), dp(16), 0)
        val labels = listOf("off" to R.string.per_app_off, "proxy" to R.string.per_app_proxy, "bypass" to R.string.per_app_bypass)
        labels.forEachIndexed { i, (mode, label) ->
            val rb = RadioButton(this)
            rb.id = 100 + i
            rb.setText(label)
            rb.isChecked = store.perAppMode == mode
            modes.addView(rb)
        }
        modes.setOnCheckedChangeListener { _, id ->
            store.perAppMode = labels[id - 100].first
            if (VpnState.running) Toast.makeText(this, R.string.reconnect_needed, Toast.LENGTH_SHORT).show()
        }
        root.addView(modes)

        val sys = CheckBox(this)
        sys.setText(R.string.show_system_apps)
        sys.setPadding(dp(8), 0, 0, 0)
        val sysLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        sysLp.setMargins(dp(16), 0, dp(16), 0)
        sys.setOnCheckedChangeListener { _, c -> showSystem = c; filter() }
        root.addView(sys, sysLp)

        val search = EditText(this)
        search.hint = getString(R.string.search)
        search.setSingleLine()
        val sLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        sLp.setMargins(dp(16), 0, dp(16), 0)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { query = s?.toString()?.trim().orEmpty(); filter() }
        })
        root.addView(search, sLp)

        val list = ListView(this)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ ->
            val a = shown[pos]
            if (!selected.add(a.pkg)) selected.remove(a.pkg)
            store.perAppList = selected
            adapter.notifyDataSetChanged()
        }
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(screen(R.string.per_app, root))

        Thread {
            val pm = packageManager
            val launcher = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
            val loaded = pm.queryIntentActivities(launcher, 0)
                .map { it.activityInfo.applicationInfo }
                .distinctBy { it.packageName }
                .filter { it.packageName != packageName }
                .map {
                    AppItem(
                        it.packageName,
                        it.loadLabel(pm).toString(),
                        try { it.loadIcon(pm) } catch (e: Exception) { null },
                        (it.flags and ApplicationInfo.FLAG_SYSTEM) != 0 && (it.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0,
                    )
                }
                .sortedWith(compareBy<AppItem> { !selected.contains(it.pkg) }.thenBy { it.label.lowercase() })
            runOnUiThread { apps = loaded; filter() }
        }.start()
    }

    private fun filter() {
        shown = apps.filter {
            (showSystem || !it.system || selected.contains(it.pkg)) &&
                (query.isEmpty() || it.label.contains(query, true) || it.pkg.contains(query, true))
        }
        adapter.notifyDataSetChanged()
    }

}
