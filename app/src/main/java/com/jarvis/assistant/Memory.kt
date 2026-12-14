package com.jarvis.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** Remembers conversations (with dates) and facts about the user. Survives app and phone restarts. */
object Memory {
    private const val FILE = "jarvis_memory.json"
    private const val MAX_TURNS = 60
    private const val MAX_FACTS = 40

    private fun load(ctx: Context): JSONObject = try {
        val f = File(ctx.filesDir, FILE)
        if (f.exists()) JSONObject(f.readText()) else JSONObject()
    } catch (e: Exception) {
        JSONObject()
    }

    private fun save(ctx: Context, o: JSONObject) {
        runCatching { File(ctx.filesDir, FILE).writeText(o.toString()) }
    }

    private fun lastOf(arr: JSONArray, max: Int): JSONArray {
        val out = JSONArray()
        for (i in maxOf(0, arr.length() - max) until arr.length()) out.put(arr.get(i))
        return out
    }

    @Synchronized
    fun addTurn(ctx: Context, user: String, jarvis: String) {
        val o = load(ctx)
        val arr = o.optJSONArray("turns") ?: JSONArray()
        arr.put(JSONObject().put("t", System.currentTimeMillis()).put("u", user).put("j", jarvis))
        o.put("turns", lastOf(arr, MAX_TURNS))
        save(ctx, o)
    }

    @Synchronized
    fun addFact(ctx: Context, fact: String) {
        val f = fact.trim()
        if (f.isEmpty()) return
        val o = load(ctx)
        val arr = o.optJSONArray("facts") ?: JSONArray()
        for (i in 0 until arr.length()) if (arr.optString(i).equals(f, ignoreCase = true)) return
        arr.put(f)
        o.put("facts", lastOf(arr, MAX_FACTS))
        save(ctx, o)
    }

    @Synchronized
    fun factsText(ctx: Context): String {
        val arr = load(ctx).optJSONArray("facts") ?: return "(none yet)"
        if (arr.length() == 0) return "(none yet)"
        return (0 until arr.length()).joinToString("\n") { "- " + arr.optString(it) }
    }

    @Synchronized
    fun recentText(ctx: Context, n: Int = 10): String {
        val arr = load(ctx).optJSONArray("turns") ?: return "(none)"
        if (arr.length() == 0) return "(none)"
        val zone = ZoneId.systemDefault()
        val today = Instant.now().atZone(zone).toLocalDate()
        val clock = DateTimeFormatter.ofPattern("HH:mm")
        val sb = StringBuilder()
        for (i in maxOf(0, arr.length() - n) until arr.length()) {
            val t = arr.getJSONObject(i)
            val at = Instant.ofEpochMilli(t.optLong("t")).atZone(zone)
            val days = ChronoUnit.DAYS.between(at.toLocalDate(), today)
            val whenText = when (days) {
                0L -> "aaj"
                1L -> "kal"
                else -> "$days din pehle"
            }
            sb.append("[$whenText ${at.format(clock)}] User: ${t.optString("u")}\n")
            sb.append("Jarvis: ${t.optString("j")}\n")
        }
        return sb.toString().trim()
    }
}
