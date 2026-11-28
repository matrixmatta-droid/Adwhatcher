package com.example.adwatcher

import kotlinx.coroutines.flow.MutableStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object EventLog {
    val lines = MutableStateFlow<List<String>>(emptyList())
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    fun add(msg: String) {
        lines.value = (listOf("${fmt.format(Date())}  $msg") + lines.value).take(100)
    }
}
