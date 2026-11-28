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
private val FORCE_LABELS = listOf("forza arresto", "arresta", "termina", "forza chiusura", "force stop")
private val CONFIRM_LABELS = listOf("forza arresto", "ok", "arresta", "termina", "force stop")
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
        callback = done
        try {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$SPOTIFY_PKG"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            EventLog.add("Impossibile aprire Info app: ${e.message}")
            endFlow(false)
            return
        }
        handler.postDelayed(timeout, 7000)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (stage == 0 || stage == 3) return
        val root = rootInActiveWindow ?: return
        if (stage == 1) {
            val n = find(root, FORCE_IDS, FORCE_LABELS) ?: return
            if (!n.isEnabled) {            // Spotify non è in esecuzione: niente da chiudere
                endFlow(true)
                return
            }
            n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            stage = 2
            confirmNotBefore = System.currentTimeMillis() + 500   // aspetta che compaia il dialogo
        } else if (stage == 2 && System.currentTimeMillis() >= confirmNotBefore) {
            val n = find(root, CONFIRM_IDS, CONFIRM_LABELS) ?: return
            n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            stage = 3
            handler.postDelayed({ endFlow(true) }, 700)
        }
    }

    private fun find(root: AccessibilityNodeInfo, ids: List<String>, labels: List<String>): AccessibilityNodeInfo? {
        for (id in ids) {
            root.findAccessibilityNodeInfosByViewId(id).firstOrNull()?.let { return clickable(it) }
        }
        return search(root, labels)
    }

    private fun search(n: AccessibilityNodeInfo?, labels: List<String>): AccessibilityNodeInfo? {
        if (n == null) return null
        val t = n.text?.toString()?.trim()?.lowercase()
        if (t != null && t in labels) clickable(n)?.let { return it }
        for (i in 0 until n.childCount) search(n.getChild(i), labels)?.let { return it }
        return null
    }

    private fun clickable(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var c: AccessibilityNodeInfo? = n
        while (c != null && !c.isClickable) c = c.parent
        return c
    }

    private fun collect(n: AccessibilityNodeInfo?, out: MutableList<String> = mutableListOf()): List<String> {
        if (n == null) return out
        if (n.isClickable) n.text?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        for (i in 0 until n.childCount) collect(n.getChild(i), out)
        return out
    }

    private fun fail() {
        val seen = collect(rootInActiveWindow).take(10).joinToString(", ")
        EventLog.add("Arresto forzato non riuscito. Pulsanti visti: $seen")
        performGlobalAction(GLOBAL_ACTION_BACK)
        endFlow(false)
    }

    private fun endFlow(ok: Boolean) {
        handler.removeCallbacks(timeout)
        val cb = callback
        callback = null
        stage = 0
        cb?.invoke(ok)
    }
}
