package com.iranunlocked.vpn.ui

import android.app.AlertDialog
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.iranunlocked.vpn.R
import com.iranunlocked.vpn.data.Profile
import com.iranunlocked.vpn.service.VpnState

/** Server list grouped by country, with auto-connect modes. */
class ServersActivity : BaseActivity() {

    private lateinit var content: LinearLayout
    private lateinit var chipRow: LinearLayout
    private lateinit var pingButton: ImageView
    private lateinit var pingProgress: ProgressBar
    private lateinit var firstChip: TextView
    private lateinit var bestChip: TextView

    private var group = GROUP_ALL
    private val expanded = HashSet<String>()
    private val pingViews = HashMap<String, TextView>()
    private var visible: List<Profile> = emptyList()
    private var busy = false
    private val stateListener: () -> Unit = { rebuild() }

    private fun dp(v: Float) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(getColor(R.color.bg))

        // ---- header
        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(dp(8f), dp(12f), dp(8f), dp(8f))
        header.addView(iconButton(R.drawable.ic_back) { finish() })
        val title = TextView(this)
        title.setText(when (store.engine) {
            "openvpn" -> R.string.servers_title_ovpn
            "psiphon" -> R.string.servers_title_psiphon
            else -> R.string.servers_title
        })
        title.textSize = 19f
        title.setTextColor(getColor(R.color.text))
        title.gravity = Gravity.CENTER
        header.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(iconButton(R.drawable.ic_add) { showAddMenu() }.also { it.setColorFilter(getColor(R.color.primary)) })
        val pingBox = FrameLayout(this)
        pingButton = iconButton(R.drawable.ic_bolt) { pingAll() }
        pingButton.setColorFilter(getColor(R.color.primary))
        pingProgress = ProgressBar(this, null, android.R.attr.progressBarStyleSmall)
        pingProgress.indeterminateTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.primary))
        pingProgress.visibility = View.GONE
        pingBox.addView(pingButton)
        pingBox.addView(pingProgress, FrameLayout.LayoutParams(dp(26f), dp(26f), Gravity.CENTER))
        header.addView(pingBox)
        header.addView(iconButton(R.drawable.ic_sort) { showMoreMenu() }.also { it.setColorFilter(getColor(R.color.text)) })
        root.addView(header)

        // ---- body
        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        body.setPadding(dp(16f), 0, dp(16f), dp(24f))
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val chipScroll = HorizontalScrollView(this)
        chipScroll.isHorizontalScrollBarEnabled = false
        chipRow = LinearLayout(this)
        chipRow.orientation = LinearLayout.HORIZONTAL
        chipScroll.addView(chipRow)
        body.addView(chipScroll)

        body.addView(buildAutoCard())

        content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        body.addView(content)

        setContentView(root)
        store.profile(store.selectedId)?.let { expanded.add(it.countryCode ?: OTHER) }

        Guide.showOnce(this, "servers", listOf(
            Guide.Step(firstChip, getString(R.string.guide_servers_auto)),
            Guide.Step(pingButton, getString(R.string.guide_servers_ping))
        ))
    }

    override fun onResume() {
        super.onResume()
        VpnState.addListener(stateListener)
        rebuild()
        classify()
    }

    /** Looks up server countries from their IPs (offline) and regroups when done. */
    private fun classify() {
        val list = store.engineProfiles()
        if (list.none { it.geoCountry.isEmpty() }) return
        Thread {
            val changed = com.iranunlocked.vpn.core.CountryDetector.classifyOffline(this, list)
            if (changed) main.post { if (!isFinishing) rebuild() }
        }.start()
    }

    override fun onDataChanged() { rebuild(); classify() }

    override fun onPause() {
        VpnState.removeListener(stateListener)
        super.onPause()
    }


    // ------------------------------------------------------------ pieces

    private fun iconButton(res: Int, onClick: () -> Unit): ImageView {
        val iv = ImageView(this)
        iv.setImageResource(res)
        val p = dp(10f)
        iv.setPadding(p, p, p, p)
        iv.layoutParams = LinearLayout.LayoutParams(dp(46f), dp(46f))
        iv.setBackgroundResource(R.drawable.bg_row)
        iv.setOnClickListener { onClick() }
        return iv
    }

    private fun buildAutoCard(): View {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.setBackgroundResource(R.drawable.bg_auto_card)
        card.setPadding(dp(18f), dp(18f), dp(18f), dp(18f))
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.setMargins(0, dp(10f), 0, dp(6f))
        card.layoutParams = lp

        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        val icon = ImageView(this)
        icon.setImageResource(R.drawable.ic_bolt)
        icon.setColorFilter(0xFFFFFFFF.toInt())
        icon.setBackgroundResource(R.drawable.bg_icon_circle_on)
        val ip = dp(13f)
        icon.setPadding(ip, ip, ip, ip)
        top.addView(icon, LinearLayout.LayoutParams(dp(54f), dp(54f)))
        val texts = LinearLayout(this)
        texts.orientation = LinearLayout.VERTICAL
        texts.setPadding(dp(14f), 0, 0, 0)
        val t1 = TextView(this)
        t1.setText(R.string.auto_connect)
        t1.textSize = 16f
        t1.typeface = Ui.bold(this)
        t1.setTextColor(getColor(R.color.primary))
        val t2 = TextView(this)
        t2.setText(R.string.auto_card_desc)
        t2.textSize = 11f
        t2.setTextColor(getColor(R.color.text_secondary))
        texts.addView(t1); texts.addView(t2)
        top.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.setOnClickListener { runAuto() }
        card.addView(top)

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(0, dp(16f), 0, 0)
        firstChip = modeChip(R.string.first_responder, R.drawable.ic_bolt) { store.autoMode = "first"; renderModes(); runAuto() }
        bestChip = modeChip(R.string.best_ping, R.drawable.ic_speed) { store.autoMode = "best"; renderModes(); runAuto() }
        val l1 = LinearLayout.LayoutParams(0, dp(50f), 1f); l1.marginEnd = dp(6f)
        val l2 = LinearLayout.LayoutParams(0, dp(50f), 1f); l2.marginStart = dp(6f)
        row.addView(firstChip, l1)
        row.addView(bestChip, l2)
        card.addView(row)
        renderModes()
        return card
    }

    private fun modeChip(text: Int, icon: Int, onClick: () -> Unit): TextView {
        val tv = TextView(this)
        tv.setText(text)
        tv.gravity = Gravity.CENTER
        tv.textSize = 13f
        tv.typeface = Ui.bold(this)
        val d = getDrawable(icon)!!.mutate()
        d.setBounds(0, 0, dp(20f), dp(20f))
        tv.setCompoundDrawablesRelative(d, null, null, null)
        tv.compoundDrawablePadding = dp(8f)
        tv.setPadding(dp(12f), 0, dp(12f), 0)
        tv.setOnClickListener { onClick() }
        return tv
    }

    private fun renderModes() {
        for ((chip, on) in listOf(firstChip to (store.autoMode != "best"), bestChip to (store.autoMode == "best"))) {
            chip.setBackgroundResource(if (on) R.drawable.bg_chip_active else R.drawable.bg_chip_soft)
            val c = getColor(if (on) R.color.primary else R.color.text_secondary)
            chip.setTextColor(c)
            chip.compoundDrawablesRelative[0]?.setTint(c)
        }
    }

    private fun setBusy(b: Boolean) {
        busy = b
        pingButton.visibility = if (b) View.INVISIBLE else View.VISIBLE
        pingProgress.visibility = if (b) View.VISIBLE else View.GONE
    }

    private fun runAuto() {
        if (busy) return
        setBusy(true)
        autoConnect(visible, { updatePing(it) }) { setBusy(false); rebuild() }
    }

    private fun pingAll() {
        if (busy) return
        setBusy(true)
        ping(visible, { updatePing(it); scheduleRegroup() }) { setBusy(false); rebuild() }
        visible.forEach { updatePing(it) }
    }

    // ------------------------------------------------------------ list

    private fun rebuild() {
        val all = store.engineProfiles()
        val subs = if (store.engine == "openvpn" || store.engine == "psiphon") emptyList() else store.subscriptions()
        if (group !in setOf(GROUP_ALL, GROUP_MANUAL, GROUP_TCP, GROUP_UDP) && subs.none { it.id == group }) group = GROUP_ALL

        // chips
        chipRow.removeAllViews()
        val groups = ArrayList<Pair<String, String>>()
        groups.add(GROUP_ALL to getString(R.string.all) + " (" + all.size + ")")
        val manual = all.count { it.subscriptionId.isEmpty() }
        if (manual > 0 && subs.isNotEmpty()) groups.add(GROUP_MANUAL to getString(R.string.manual) + " ($manual)")
        subs.forEach { s -> groups.add(s.id to s.name.ifEmpty { "Sub" } + " (" + all.count { it.subscriptionId == s.id } + ")") }
        // OpenVPN: offer TCP / UDP groups
        if (store.engine == "openvpn") {
            val tcp = all.count { it.network == "tcp" }
            val udp = all.size - tcp
            if (tcp > 0 && udp > 0) {
                groups.add(GROUP_TCP to getString(R.string.group_tcp) + " ($tcp)")
                groups.add(GROUP_UDP to getString(R.string.group_udp) + " ($udp)")
            }
        }
        if (groups.size > 1) {
            for ((id, label) in groups) {
                val tv = TextView(this)
                tv.text = label
                tv.textSize = 11f
                tv.typeface = Ui.regular(this)
                tv.setPadding(dp(14f), dp(7f), dp(14f), dp(7f))
                val on = id == group
                tv.setBackgroundResource(if (on) R.drawable.bg_segment_on else R.drawable.bg_chip_soft)
                tv.setTextColor(if (on) 0xFFFFFFFF.toInt() else getColor(R.color.text))
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.setMargins(0, dp(4f), dp(8f), dp(4f))
                tv.setOnClickListener { group = id; rebuild() }
                chipRow.addView(tv, lp)
            }
        }

        visible = when (group) {
            GROUP_ALL -> all
            GROUP_MANUAL -> all.filter { it.subscriptionId.isEmpty() }
            GROUP_TCP -> all.filter { it.network == "tcp" }
            GROUP_UDP -> all.filter { it.network != "tcp" }
            else -> all.filter { it.subscriptionId == group }
        }

        content.removeAllViews()
        pingViews.clear()
        if (visible.isEmpty()) {
            val empty = TextView(this)
            empty.setText(when (store.engine) {
                "openvpn" -> R.string.empty_list_ovpn
                "psiphon" -> R.string.empty_list_psiphon
                else -> R.string.empty_list
            })
            empty.gravity = Gravity.CENTER
            empty.textSize = 13f
            empty.typeface = Ui.regular(this)
            empty.setTextColor(getColor(R.color.text_secondary))
            empty.setPadding(dp(24f), dp(48f), dp(24f), dp(12f))
            content.addView(empty)

            // "Fetch servers" button
            val fetchBtn = android.widget.Button(this).apply {
                text = getString(R.string.fetch_servers)
                typeface = Ui.bold(this@ServersActivity)
                textSize = 14f
                setTextColor(0xFFFFFFFF.toInt())
                setBackgroundColor(getColor(R.color.primary))
                setPadding(dp(24f), dp(12f), dp(24f), dp(12f))
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.gravity = Gravity.CENTER_HORIZONTAL
                lp.topMargin = dp(8f)
                layoutParams = lp
            }
            fetchBtn.setOnClickListener {
                fetchBtn.isEnabled = false
                fetchBtn.text = getString(R.string.fetching_servers)
                Thread {
                    val results = com.iranunlocked.vpn.data.SubscriptionUpdater.updateAll(this)
                    main.post {
                        if (isFinishing) return@post
                        fetchBtn.isEnabled = true
                        fetchBtn.text = getString(R.string.fetch_servers)
                        onDataChanged()
                        val total = results.sumOf { it.count }
                        val errors = results.filter { it.error != null }
                        val success = results.filter { it.error == null }
                        val msg = buildString {
                            if (total > 0) {
                                append(LocaleHelper.loc("✅ $total servers received", "✅ $total سرور دریافت شد"))
                                if (errors.isNotEmpty()) {
                                    append(LocaleHelper.loc("\n⚠️ ${errors.size} subscriptions had errors", "\n⚠️ ${errors.size} ساب‌اسکریپشن خطا داشت"))
                                }
                            } else if (errors.isNotEmpty()) {
                                append(LocaleHelper.loc("❌ Error getting servers", "❌ خطا در دریافت سرورها"))
                                for (e in errors) append("\n${e.sub.name}: ${e.error}")
                            } else {
                                append(LocaleHelper.loc("No servers found", "سروری یافت نشد"))
                            }
                        }
                        toast(msg)
                        rebuild()
                    }
                }.start()
            }
            content.addView(fetchBtn)
            return
        }

        // total count line
        val total = TextView(this)
        total.text = getString(R.string.servers_total, visible.size)
        total.textSize = 12f
        total.typeface = Ui.bold(this)
        total.setTextColor(getColor(R.color.text_secondary))
        total.setPadding(dp(4f), dp(8f), dp(4f), dp(8f))
        content.addView(total)

        // servers that failed the ping go into a separate "not working" section
        val dead = visible.filter { it.delay == -2L }
        val live = visible.filter { it.delay != -2L }

        val byCountry = live.groupBy { it.countryCode ?: OTHER }
        // countries with a working server first, fastest first; untested and unknown at the end
        fun best(l: List<Profile>) = l.filter { it.delay > 0 }.minOfOrNull { it.delay } ?: Long.MAX_VALUE
        val ordered = byCountry.entries.sortedWith(
            compareBy<Map.Entry<String, List<Profile>>> { it.key == OTHER }
                .thenBy { if (store.sortByPing) best(it.value) else 0L }
                .thenByDescending { it.value.size }
        )
        for ((code, list) in ordered) content.addView(countryCard(code, list))
        if (dead.isNotEmpty()) content.addView(deadCard(dead))
    }

    /** A collapsible card holding the servers that failed the ping on this network. */
    private fun deadCard(list: List<Profile>): View {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.setBackgroundResource(R.drawable.bg_card)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.setMargins(0, dp(6f), 0, dp(6f))
        card.layoutParams = lp

        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        head.setPadding(dp(18f), dp(16f), dp(18f), dp(16f))
        val title = TextView(this)
        title.text = getString(R.string.dead_servers_title) + "  (" + list.size + ")"
        title.textSize = 13f
        title.typeface = Ui.bold(this)
        title.setTextColor(getColor(R.color.bad))
        head.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val arrow = ImageView(this)
        arrow.setImageResource(R.drawable.ic_expand)
        head.addView(arrow, LinearLayout.LayoutParams(dp(26f), dp(26f)))
        card.addView(head)

        val rows = LinearLayout(this)
        rows.orientation = LinearLayout.VERTICAL
        rows.setPadding(dp(8f), 0, dp(8f), dp(10f))
        for (p in list) rows.addView(serverRow(p))
        rows.visibility = View.GONE
        arrow.rotation = 0f
        card.addView(rows)
        head.setOnClickListener {
            val open = rows.visibility != View.VISIBLE
            rows.visibility = if (open) View.VISIBLE else View.GONE
            arrow.rotation = if (open) 180f else 0f
        }
        return card
    }

    private fun countryCard(code: String, list: List<Profile>): View {
        val realCode = if (code == OTHER) null else code
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        val hasSelected = list.any { it.id == store.selectedId }
        card.setBackgroundResource(if (hasSelected) R.drawable.bg_card_selected else R.drawable.bg_card)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.setMargins(0, dp(6f), 0, dp(6f))
        card.layoutParams = lp

        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        head.setPadding(dp(18f), dp(16f), dp(18f), dp(16f))
        val flag = FlagView(this)
        flag.emoji = Ui.flagEmoji(realCode)
        head.addView(flag, LinearLayout.LayoutParams(dp(52f), dp(52f)))

        val texts = LinearLayout(this)
        texts.orientation = LinearLayout.VERTICAL
        texts.setPadding(dp(16f), 0, dp(8f), 0)
        val name = TextView(this)
        name.text = Ui.countryName(this, realCode)
        name.textSize = 16f
        name.typeface = Ui.bold(this)
        name.setTextColor(getColor(R.color.text))
        val count = TextView(this)
        val best = list.filter { it.delay > 0 }.minByOrNull { it.delay }
        count.text = getString(R.string.servers_count, list.size) +
            (if (best != null) "  ·  " + getString(R.string.ping_ms, best.delay.toInt()) else "")
        count.textSize = 11f
        count.typeface = Ui.regular(this)
        count.setTextColor(getColor(R.color.text_secondary))
        texts.addView(name); texts.addView(count)
        head.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val arrow = ImageView(this)
        arrow.setImageResource(R.drawable.ic_expand)
        head.addView(arrow, LinearLayout.LayoutParams(dp(26f), dp(26f)))
        card.addView(head)

        val rows = LinearLayout(this)
        rows.orientation = LinearLayout.VERTICAL
        rows.setPadding(dp(8f), 0, dp(8f), dp(10f))
        val sorted = if (store.sortByPing) list.sortedWith(compareBy<Profile> {
            when { it.delay > 0 -> 0; it.delay == -1L -> 1; else -> 2 }
        }.thenBy { if (it.delay > 0) it.delay else 0 }) else list
        for (p in sorted) rows.addView(serverRow(p))
        card.addView(rows)

        val isOpen = expanded.contains(code)
        rows.visibility = if (isOpen) View.VISIBLE else View.GONE
        arrow.rotation = if (isOpen) 180f else 0f
        head.setOnClickListener {
            val open = rows.visibility != View.VISIBLE
            rows.visibility = if (open) View.VISIBLE else View.GONE
            arrow.animate().rotation(if (open) 180f else 0f).setDuration(150).start()
            if (open) expanded.add(code) else expanded.remove(code)
        }
        return card
    }

    private fun serverRow(p: Profile): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
        row.setBackgroundResource(if (p.id == store.selectedId) R.drawable.bg_row_selected else R.drawable.bg_row)

        val texts = LinearLayout(this)
        texts.orientation = LinearLayout.VERTICAL
        val name = TextView(this)
        name.text = p.name
        name.textSize = 12f
        name.typeface = Ui.bold(this)
        name.setTextColor(getColor(R.color.text))
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.END
        name.textDirection = View.TEXT_DIRECTION_ANY_RTL
        val info = TextView(this)
        info.text = p.displayProtocol
        info.textSize = 11f
        info.typeface = Ui.regular(this)
        info.setTextColor(getColor(R.color.primary))
        info.maxLines = 1
        texts.addView(name); texts.addView(info)
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val ping = TextView(this)
        ping.textSize = 11f
        ping.typeface = Ui.bold(this)
        ping.gravity = Gravity.CENTER
        ping.minWidth = dp(64f)
        row.addView(ping)
        pingViews[p.id] = ping
        updatePing(p)

        row.setOnClickListener {
            select(p)
            rebuild()
            if (VpnState.status == VpnState.Status.STOPPED) finish() // back to home with the new choice
        }
        row.setOnLongClickListener { showProfileMenu(p) { updatePing(p) }; true }
        return row
    }

    private val regroup = Runnable { if (!isFinishing) rebuild() }

    /** Countries arrive one by one from probes; regroup at most every 1.5 s. */
    private fun scheduleRegroup() {
        main.removeCallbacks(regroup)
        main.postDelayed(regroup, 1500)
    }

    private fun updatePing(p: Profile) {
        val tv = pingViews[p.id] ?: return
        when {
            testing.contains(p.id) -> { tv.text = "…"; tv.setTextColor(getColor(R.color.text_secondary)) }
            p.delay > 0 -> {
                tv.text = getString(R.string.ping_ms, p.delay.toInt())
                tv.setTextColor(getColor(when {
                    p.delay < 400 -> R.color.good
                    p.delay < 1000 -> R.color.mid
                    else -> R.color.bad
                }))
            }
            p.delay == -2L -> { tv.setText(R.string.ping_failed); tv.setTextColor(getColor(R.color.bad)) }
            else -> tv.text = ""
        }
    }

    private fun showMoreMenu() {
        val items = arrayOf(
            getString(if (store.sortByPing) R.string.sort_off_action else R.string.sort_by_ping),
            getString(R.string.update_subs),
            getString(R.string.delete_failed),
            getString(R.string.delete_all),
        )
        AlertDialog.Builder(this).setItems(items) { _, which ->
            when (which) {
                0 -> { store.sortByPing = !store.sortByPing; rebuild() }
                1 -> { setBusy(true); updateSubscriptions(false, store.engine) { setBusy(false) } }
                2 -> {
                    val ids = visible.filter { it.delay == -2L }.map { it.id }.toSet()
                    store.saveProfiles(store.profiles().filter { it.id !in ids }); rebuild()
                }
                3 -> AlertDialog.Builder(this).setMessage(R.string.confirm_delete_all)
                    .setPositiveButton(R.string.delete) { _, _ ->
                        val ids = visible.map { it.id }.toSet()
                        store.saveProfiles(store.profiles().filter { it.id !in ids }); rebuild()
                    }
                    .setNegativeButton(R.string.cancel, null).show()
            }
        }.show()
    }

    companion object {
        private const val GROUP_ALL = "__all"
        private const val GROUP_MANUAL = "__manual"
        private const val GROUP_TCP = "__tcp"
        private const val GROUP_UDP = "__udp"
        private const val OTHER = "__other"
    }
}
