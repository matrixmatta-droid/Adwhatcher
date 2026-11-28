package com.example.adwatcher

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

private const val SPOTIFY_PKG = "com.spotify.music"
private val FORCE_LABELS = listOf(
    "forza arresto", "forza l'arresto", "arresto forzato", "arresta", "termina", "forza chiusura", "force stop"
)
private val CONFIRM_LABELS = listOf("ok", "forza arresto", "arresta", "arresto forzato", "termina", "force stop")
private val FORCE_IDS = listOf("com.android.settings:id/right_button", "com.android.settings:id/force_stop_button")
private val CONFIRM_IDS = listOf("android:id/button1")

/** Reagisce solo alle finestre di com.android.settings e solo quando lo chiede AdWatcherService. */
class AdAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var instance: AdAccessibilityService? = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private var stage = 0            // 0 inattivo, 1 cerco "Forza arresto", 2 cerco conferma, 3 fatto
    private var confirmNotBefore = 0L
    private var eventCount = 0
    private var callback: ((Boolean) -> Unit)? = null
    private val timeout = Runnable { fail() }

    override fun onServiceConnected() {
        instance = this
        EventLog.add("Accessibilità connessa")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {}

    fun forceStopSpotify(done: (Boolean) -> Unit) {
        if (stage != 0) { done(false); return }
        stage = 1
        eventCount = 0
        callback = done
        try {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$SPOTIFY_PKG"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            EventLog.add("Richiesta apertura Info app inviata")
        } catch (e: Exception) {
            EventLog.add("Impossibile aprire Info app: ${e.message}")
            endFlow(false)
            return
        }
        handler.postDelayed(timeout, 8000)
        handler.postDelayed(poll, 300)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (stage == 0 || stage == 3) return
        eventCount++
        step()
    }

    /** Controlla ogni 250 ms, senza dipendere solo dagli eventi. */
    private val poll = object : Runnable {
        override fun run() {
            if (stage == 0 || stage == 3) return
            step()
            handler.postDelayed(this, 250)
        }
    }

    private fun settingsRoot(): AccessibilityNodeInfo? =
        rootInActiveWindow ?: windows.firstOrNull { it.root?.packageName == "com.android.settings" }?.root

    private fun step() {
        val root = settingsRoot() ?: return
        if (root.packageName?.toString() != "com.android.settings") return
        if (stage == 1) {
            val n = find(root, FORCE_IDS, FORCE_LABELS) ?: return
            if (!n.isEnabled) {            // Spotify non è in esecuzione: niente da chiudere
                EventLog.add("Pulsante disattivato: Spotify già chiuso")
                endFlow(true)
                return
            }
            n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            EventLog.add("Cliccato 'Forza arresto'")
            stage = 2
            confirmNotBefore = System.currentTimeMillis() + 500   // aspetta che compaia il dialogo
        } else if (stage == 2 && System.currentTimeMillis() >= confirmNotBefore) {
            val n = find(root, CONFIRM_IDS, CONFIRM_LABELS) ?: return
            n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            EventLog.add("Cliccata conferma")
            stage = 3
            handler.postDelayed({ endFlow(true) }, 700)
        }
    }

    private fun matches(t: String, labels: List<String>) =
        labels.any { t == it || (it.length > 4 && t.length < 26 && t.contains(it)) }

    private fun find(root: AccessibilityNodeInfo, ids: List<String>, labels: List<String>): AccessibilityNodeInfo? {
        for (id in ids) {
            root.findAccessibilityNodeInfosByViewId(id).firstOrNull()?.let { return clickable(it) }
        }
        return search(root, labels)
    }

    private fun search(n: AccessibilityNodeInfo?, labels: List<String>): AccessibilityNodeInfo? {
        if (n == null) return null
        val t = (n.text ?: n.contentDescription)?.toString()?.trim()?.lowercase()
        if (t != null && matches(t, labels)) clickable(n)?.let { return it }
        for (i in 0 until n.childCount) search(n.getChild(i), labels)?.let { return it }
        return null
    }

    private fun clickable(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var c: AccessibilityNodeInfo? = n
        while (c != null && !c.isClickable) c = c.parent
        return c
    }

    /** Tutti i testi visibili (anche non cliccabili), per la diagnostica. */
    private fun collect(n: AccessibilityNodeInfo?, out: MutableList<String> = mutableListOf()): List<String> {
        if (n == null) return out
        (n.text ?: n.contentDescription)?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        for (i in 0 until n.childCount) collect(n.getChild(i), out)
        return out
    }

    private fun fail() {
        val root = rootInActiveWindow
        val seen = collect(root).distinct().take(15).joinToString(" | ")
        EventLog.add(
            "Arresto forzato fallito (stage=$stage, finestra=${root?.packageName ?: "nessuna"}, " +
                "eventi Impostazioni=$eventCount). Testi: $seen"
        )
        performGlobalAction(GLOBAL_ACTION_BACK)
        endFlow(false)
    }

    private fun endFlow(ok: Boolean) {
        handler.removeCallbacks(timeout)
        handler.removeCallbacks(poll)
        val cb = callback
        callback = null
        stage = 0
        cb?.invoke(ok)
    }
}
