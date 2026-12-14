package com.starsyria.lionproxi

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Daily/monthly tunnel traffic counters (bytes), kept locally. */
object Usage {
    private lateinit var prefs: SharedPreferences
    val today = MutableStateFlow(0L)
    val month = MutableStateFlow(0L)
    private var curDay = ""
    private var dayBytes = 0L
    private var monthBytes = 0L
    private var lastSave = 0L

    private fun dayKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    fun monthKey(): String = dayKey().substring(0, 7)

    fun init(ctx: Context) {
        prefs = ctx.applicationContext.getSharedPreferences("usage", Context.MODE_PRIVATE)
        synchronized(this) { load(dayKey()) }
    }

    private fun load(d: String) {
        curDay = d
        dayBytes = prefs.getLong("d:$d", 0L)
        val ym = d.substring(0, 7)
        monthBytes = prefs.all.entries.filter { it.key.startsWith("d:$ym") }.sumOf { (it.value as? Long) ?: 0L }
        today.value = dayBytes
        month.value = monthBytes
    }

    @Synchronized
    fun add(bytes: Long) {
        if (bytes <= 0) return
        val d = dayKey()
        if (d != curDay) {
            save()
            load(d)
        }
        dayBytes += bytes
        monthBytes += bytes
        today.value = dayBytes
        month.value = monthBytes
        if (SystemClock.elapsedRealtime() - lastSave > 15_000) save()
    }

    @Synchronized
    fun save() {
        if (curDay.isEmpty()) return
        prefs.edit().putLong("d:$curDay", dayBytes).apply()
        lastSave = SystemClock.elapsedRealtime()
    }

    fun capNotified(): Boolean = prefs.getString("capNotified", "") == monthKey()
    fun markCapNotified() { prefs.edit().putString("capNotified", monthKey()).apply() }
}
