package com.example.adwatcher

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

object ShizukuHelper {

    fun running(): Boolean = try { Shizuku.pingBinder() } catch (_: Throwable) { false }

    fun granted(): Boolean = try {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) { false }

    fun ready(): Boolean = running() && granted()

    fun requestPermission() {
        try { Shizuku.requestPermission(1001) } catch (_: Throwable) {}
    }

    /** Esegue un comando di shell con i permessi di Shizuku. Da chiamare FUORI dal thread principale. */
    fun run(cmd: String): Boolean = try {
        val m = Shizuku::class.java.getDeclaredMethod(
            "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
        )
        m.isAccessible = true
        val p = m.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process
        p.waitFor() == 0
    } catch (e: Throwable) {
        EventLog.add("Shizuku: errore ${e.cause?.message ?: e.message}")
        false
    }
}
