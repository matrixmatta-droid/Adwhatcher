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

    /** Riavvio silenzioso: dopo l'arresto Spotify riparte in background, senza aprire la sua schermata. */
    var silent: Boolean
        get() = sp.getBoolean("silent", true)
        set(v) = sp.edit().putBoolean("silent", v).apply()

    /** Apprendimento automatico: regola i tempi in base ai tentativi registrati. */
    var learning: Boolean
        get() = sp.getBoolean("learning", true)
        set(v) = sp.edit().putBoolean("learning", v).apply()

    /** Dopo quanti ms senza ripartenza silenziosa si apre Spotify in primo piano (appreso). */
    var fallbackMs: Long
        get() = sp.getLong("fallback_ms", 3600L)
        set(v) = sp.edit().putLong("fallback_ms", v).apply()

    /** Nel prompt esportato includi i titoli dei brani (di default nascosti). */
    var includeTitles: Boolean
        get() = sp.getBoolean("include_titles", false)
        set(v) = sp.edit().putBoolean("include_titles", v).apply()

    var mode: Mode
        get() = runCatching { Mode.valueOf(sp.getString("mode", Mode.RESTART.name)!!) }
            .getOrDefault(Mode.RESTART)
        set(v) = sp.edit().putString("mode", v.name).apply()
}
