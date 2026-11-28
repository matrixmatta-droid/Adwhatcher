package com.example.adwatcher

import android.content.Context

enum class Mode { RESTART, MUTE, FORCE_STOP, SHIZUKU }

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = sp.getBoolean("enabled", false)
        set(v) = sp.edit().putBoolean("enabled", v).apply()

    var delayMs: Long
        get() = sp.getLong("delay_v2", 0L)
        set(v) = sp.edit().putLong("delay_v2", v).apply()

    var mode: Mode
        get() = runCatching { Mode.valueOf(sp.getString("mode", Mode.RESTART.name)!!) }
            .getOrDefault(Mode.RESTART)
        set(v) = sp.edit().putString("mode", v.name).apply()
}
