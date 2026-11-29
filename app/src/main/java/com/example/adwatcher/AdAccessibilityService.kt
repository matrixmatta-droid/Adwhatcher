package com.example.adwatcher

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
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
    private var foundLogged = false
    private var retryCount = 0
    private var clickedAt = 0L
    private var overlay: View? = null
    private var callback: ((Boolean) -> Unit)? = null
    private val timeout = Runnable { fail() }

    override fun onServiceConnected() {
        instance = this
        EventLog.init(this)
        EventLog.add("Accessibilità connessa")
        addOverlay()
    }

    /** Finestra invisibile da 1 px: l'app risulta sempre "visibile" e Android non blocca l'avvio di Info app. */
    private fun addOverlay() {
        if (overlay != null) return
        try {
            val wm = getSystemService(WINDOW_SERVICE) as WindowManager
            val type = if (Settings.canDrawOverlays(this))
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            val lp = WindowManager.LayoutParams(
                1, 1, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.TOP or Gravity.START
            val v = View(this)
            wm.addView(v, lp)
            overlay = v
            EventLog.add("Finestra di servizio attiva (${if (type == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY) "overlay" else "accessibilità"})")
        } catch (e: Exception) {
            EventLog.add("Finestra di servizio non creata: ${e.message}")
        }
    }

    private fun removeOverlay() {
        overlay?.let {
            try { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) } catch (_: Exception) {}
        }
        overlay = null
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        removeOverlay()
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {}

    private fun launchInfoApp(): Boolean = try {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$SPOTIFY_PKG"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (e: Exception) {
        EventLog.add("Impossibile aprire Info app: ${e.message}")
        false
    }

    /** Se Info app non è visibile dopo 1,8 s, ripete l'apertura (fino a 3 volte). */
    private val retry = object : Runnable {
        override fun run() {
            if (stage != 1 || foundLogged) return
            retryCount++
            EventLog.add("Info app non visibile: nuovo tentativo $retryCount")
            launchInfoApp()
            if (retryCount < 3) handler.postDelayed(this, 1000)
        }
    }

    fun forceStopSpotify(done: (Boolean) -> Unit) {
        if (stage != 0) { done(false); return }
        stage = 1
        eventCount = 0
        foundLogged = false
        callback = done
        if (!launchInfoApp()) {
            endFlow(false)
            return
        }
        EventLog.add("Richiesta apertura Info app inviata")
        retryCount = 0
        handler.postDelayed(retry, 1200)
        handler.postDelayed(timeout, 8000)
        handler.postDelayed(poll, 100)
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
            handler.postDelayed(this, 80)
        }
    }

    private fun settingsRoot(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        if (active?.packageName?.toString() == "com.android.settings") return active
        return windows.firstOrNull { it.root?.packageName?.toString() == "com.android.settings" }?.root
    }

    private fun step() {
        val root = settingsRoot() ?: return
        if (root.packageName?.toString() != "com.android.settings") return
        if (!foundLogged) {
            foundLogged = true
            EventLog.add("Info app visibile")
        }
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
            clickedAt = System.currentTimeMillis()
            confirmNotBefore = clickedAt + 100
        } else if (stage == 2 && System.currentTimeMillis() >= confirmNotBefore) {
            // clicca la conferma solo quando il dialogo è davvero comparso (o dopo 700 ms in ogni caso)
            val hasDialog = root.findAccessibilityNodeInfosByViewId("android:id/button1").isNotEmpty() ||
                search(root, listOf("annulla", "cancel")) != null
            if (!hasDialog && System.currentTimeMillis() - clickedAt < 700) return
            val n = find(root, CONFIRM_IDS, CONFIRM_LABELS) ?: return
            n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            EventLog.add("Cliccata conferma")
            stage = 3
            handler.postDelayed({ endFlow(true) }, 300)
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
        val wins = windows.joinToString(",") { it.root?.packageName?.toString() ?: "?" }
        EventLog.add(
            "Arresto forzato fallito (stage=$stage, finestra=${root?.packageName ?: "nessuna"}, finestre=[$wins], " +
                "eventi Impostazioni=$eventCount). Testi: $seen"
        )
        if (root?.packageName?.toString() == "com.android.settings") performGlobalAction(GLOBAL_ACTION_BACK)
        endFlow(false)
    }

    private fun endFlow(ok: Boolean) {
        handler.removeCallbacks(timeout)
        handler.removeCallbacks(poll)
        handler.removeCallbacks(retry)
        val cb = callback
        callback = null
        stage = 0
        cb?.invoke(ok)
    }
}
