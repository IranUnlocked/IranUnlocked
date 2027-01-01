package com.iranunlocked.admin

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Simple on-device admin activity log.
 * Stores JSON array in internal storage, keeps the last 500 entries.
 */
object AdminLog {

    private const val FILE = "admin_log.json"
    private const val MAX = 500

    data class Entry(val time: Long, val action: String, val detail: String)

    fun log(ctx: Context, action: String, detail: String = "") {
        val arr = readArr(ctx)
        val obj = JSONObject()
        obj.put("t", System.currentTimeMillis())
        obj.put("a", action)
        obj.put("d", detail)
        arr.put(obj)
        // trim oldest
        while (arr.length() > MAX) arr.remove(0)
        file(ctx).writeText(arr.toString())
    }

    fun entries(ctx: Context): List<Entry> {
        val arr = readArr(ctx)
        val list = mutableListOf<Entry>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            list.add(Entry(o.optLong("t"), o.optString("a", ""), o.optString("d", "")))
        }
        return list.reversed() // newest first
    }

    fun clear(ctx: Context) { file(ctx).delete() }

    fun formatTime(ts: Long): String {
        val sdf = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("Asia/Tehran")
        return sdf.format(Date(ts))
    }

    private fun file(ctx: Context) = File(ctx.filesDir, FILE)

    private fun readArr(ctx: Context): JSONArray {
        val f = file(ctx)
        if (!f.exists()) return JSONArray()
        return try { JSONArray(f.readText()) } catch (_: Exception) { JSONArray() }
    }
}
