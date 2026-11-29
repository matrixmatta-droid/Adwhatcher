package com.example.adwatcher

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Registra ogni tentativo (esito, durata, schermo, piano B) per statistiche e auto-regolazione. */
object Stats {
    data class Ev(
        val t: Long, val mode: String, val silent: Boolean, val ok: Boolean,
        val ms: Long, val screenOn: Boolean, val fallback: Boolean
    )

    data class Summary(
        val total: Int, val ok: Int, val fail: Int, val rate: Int,
        val medianMs: Long, val fallbacks: Int, val last: Int
    )

    val tick = MutableStateFlow(0)
    private var sp: SharedPreferences? = null
    private var cache: MutableList<Ev>? = null

    fun init(ctx: Context) {
        if (sp == null) sp = ctx.applicationContext.getSharedPreferences("stats", Context.MODE_PRIVATE)
    }

    @Synchronized
    fun events(): List<Ev> {
        cache?.let { return it }
        val list = mutableListOf<Ev>()
        try {
            val arr = JSONArray(sp?.getString("events", "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    Ev(o.getLong("t"), o.getString("m"), o.getBoolean("s"), o.getBoolean("ok"),
                        o.getLong("ms"), o.getBoolean("sc"), o.getBoolean("fb"))
                )
            }
        } catch (_: Exception) {}
        cache = list
        return list
    }

    @Synchronized
    fun record(e: Ev) {
        val kept = (events() + e).takeLast(150).toMutableList()
        cache = kept
        val arr = JSONArray()
        kept.forEach {
            arr.put(
                JSONObject().put("t", it.t).put("m", it.mode).put("s", it.silent).put("ok", it.ok)
                    .put("ms", it.ms).put("sc", it.screenOn).put("fb", it.fallback)
            )
        }
        sp?.edit()?.putString("events", arr.toString())?.apply()
        tick.value = tick.value + 1
    }

    @Synchronized
    fun clear() {
        cache = mutableListOf()
        sp?.edit()?.remove("events")?.apply()
        tick.value = tick.value + 1
    }

    fun summary(): Summary {
        val ev = events()
        val ok = ev.count { it.ok }
        val last = ev.takeLast(20)
        val rate = if (last.isEmpty()) 0 else last.count { it.ok } * 100 / last.size
        val times = ev.filter { it.ok && it.ms > 0 }.takeLast(30).map { it.ms }.sorted()
        val med = if (times.isEmpty()) 0L else times[times.size / 2]
        return Summary(ev.size, ok, ev.size - ok, rate, med, ev.count { it.fallback }, last.size)
    }
}

/** Auto-regolazione basata sui dati raccolti. Due regole semplici, tutte locali. */
object Tuner {
    fun apply(ctx: Context) {
        val p = Prefs(ctx)
        if (!p.learning) return

        val shz = Stats.events().filter { it.mode == Mode.SHIZUKU.name && it.silent }

        // 1) se il riavvio silenzioso ha bisogno del piano B quasi sempre, lo disattiva
        val recent = shz.takeLast(6)
        if (p.silent && recent.size >= 4 && recent.count { it.fallback } >= 3) {
            p.silent = false
            EventLog.add("Apprendimento: il riavvio silenzioso non funziona, lo disattivo")
            Alerts.info(
                ctx, "Riavvio silenzioso disattivato",
                "Spotify non ripartiva da solo: ho tolto la modalità silenziosa. Puoi riattivarla dalla schermata Modalità."
            )
        }

        // 2) regola da sola l'attesa prima del piano B in base ai tempi reali di successo
        val good = shz.filter { it.ok && !it.fallback }.takeLast(10).map { it.ms }.sorted()
        if (good.size >= 3) {
            val target = (good[good.size / 2] * 1.3).toLong().coerceIn(2500L, 6000L)
            if (target != p.fallbackMs) {
                p.fallbackMs = target
                EventLog.add("Apprendimento: piano B dopo $target ms")
            }
        }

        // 3) avvisa se gli ultimi tentativi falliscono tutti
        val lastFive = Stats.events().takeLast(5)
        if (lastFive.size == 5 && lastFive.none { it.ok }) {
            Alerts.info(
                ctx, "Salto pubblicità in difficoltà",
                "Gli ultimi 5 tentativi sono falliti. Controlla Shizuku e le autorizzazioni."
            )
        }
    }
}
