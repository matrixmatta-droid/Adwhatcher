package com.example.adwatcher

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object EventLog {
    val lines = MutableStateFlow<List<String>>(emptyList())
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private var sp: SharedPreferences? = null

    fun init(ctx: Context) {
        if (sp != null) return
        sp = ctx.applicationContext.getSharedPreferences("eventlog", Context.MODE_PRIVATE)
        val saved = sp?.getString("log", "").orEmpty()
        if (saved.isNotEmpty() && lines.value.isEmpty()) lines.value = saved.split("\n").take(100)
    }

    fun add(msg: String) {
        val clean = msg.replace('\n', ' ')
        lines.value = (listOf("${fmt.format(Date())}  $clean") + lines.value).take(100)
        sp?.edit()?.putString("log", lines.value.joinToString("\n"))?.apply()
    }

    fun clear() {
        lines.value = emptyList()
        sp?.edit()?.remove("log")?.apply()
    }
}
