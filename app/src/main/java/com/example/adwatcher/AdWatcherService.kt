package com.example.adwatcher

import android.content.ComponentName
import android.content.Intent
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService

private const val SPOTIFY = "com.spotify.music"
private const val COOLDOWN_MS = 15_000L      // nessuna azione per 15 s dopo un riavvio
private const val FAIL_WINDOW_MS = 60_000L   // un'altra pubblicità entro 60 s = riavvio "inutile"
private const val MAX_CONSECUTIVE = 3        // dopo 3 riavvii inutili di fila: stop automatico

class AdWatcherService : NotificationListenerService() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var prefs: Prefs
    private var msm: MediaSessionManager? = null
    private var audio: AudioManager? = null
    private var controller: MediaController? = null
    private var lastActionAt = 0L
    private var pending = false
    private var consecutive = 0
    private var muted = false
    private var lastLoggedId: String? = null

    private val listenerComponent by lazy { ComponentName(this, AdWatcherService::class.java) }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = evaluate(metadata)
    }

    private val sessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { attach(it) }

    override fun onListenerConnected() {
        prefs = Prefs(this)
        audio = getSystemService(AudioManager::class.java)
        msm = getSystemService(MediaSessionManager::class.java)
        msm?.addOnActiveSessionsChangedListener(sessionsListener, listenerComponent)
        attach(msm?.getActiveSessions(listenerComponent))
        EventLog.add("Servizio connesso")
    }

    override fun onListenerDisconnected() {
        unmuteIfNeeded()
        controller?.unregisterCallback(controllerCallback)
        msm?.removeOnActiveSessionsChangedListener(sessionsListener)
        handler.removeCallbacksAndMessages(null)
        pending = false
        EventLog.add("Servizio disconnesso")
    }

    private fun attach(list: List<MediaController>?) {
        controller?.unregisterCallback(controllerCallback)
        controller = list?.firstOrNull { it.packageName == SPOTIFY }
        controller?.let {
            it.registerCallback(controllerCallback)
            evaluate(it.metadata)
        }
    }

    private fun isAd(md: MediaMetadata): Boolean {
        val id = md.getString(MediaMetadata.METADATA_KEY_MEDIA_ID).orEmpty()
        val title = md.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        val artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
        if (id != lastLoggedId) {
            lastLoggedId = id
            EventLog.add("meta: id=$id | title=$title | artist=$artist")
        }
        return id.startsWith("spotify:ad") ||
            title.equals("Advertisement", true) ||
            title.equals("Pubblicità", true) ||
            (artist.isEmpty() && title.equals("Spotify", true))
    }

    private fun evaluate(md: MediaMetadata?) {
        if (md == null || !prefs.enabled) {
            unmuteIfNeeded()
            return
        }
        if (!isAd(md)) {
            unmuteIfNeeded()
            return
        }
        when (prefs.mode) {
            Mode.MUTE -> muteNow()
            Mode.RESTART -> scheduleRestart()
        }
    }

    // ---------- Modalità MUTE ----------
    private fun muteNow() {
        if (muted) return
        try {
            audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
            muted = true
            EventLog.add("Pubblicità: audio disattivato")
        } catch (e: Exception) {
            EventLog.add("Errore mute: ${e.message}")
        }
    }

    private fun unmuteIfNeeded() {
        if (!muted) return
        try {
            audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
        } catch (e: Exception) {
            EventLog.add("Errore unmute: ${e.message}")
        }
        muted = false
        EventLog.add("Fine pubblicità: audio riattivato")
    }

    // ---------- Modalità RESTART ----------
    private fun scheduleRestart() {
        val now = System.currentTimeMillis()
        if (pending || now - lastActionAt < COOLDOWN_MS) return

        consecutive = if (now - lastActionAt < FAIL_WINDOW_MS) consecutive + 1 else 0
        if (consecutive >= MAX_CONSECUTIVE) {
            prefs.enabled = false
            consecutive = 0
            EventLog.add("Troppi riavvii inutili di fila: monitoraggio disattivato")
            return
        }

        pending = true
        EventLog.add("Pubblicità rilevata, riavvio tra ${prefs.delayMs} ms")
        handler.postDelayed({ restartSpotify() }, prefs.delayMs)
    }

    private fun freshSpotifyController(): MediaController? =
        msm?.getActiveSessions(listenerComponent)?.firstOrNull { it.packageName == SPOTIFY }

    private fun restartSpotify() {
        try {
            controller?.transportControls?.stop()
        } catch (e: Exception) {
            EventLog.add("Errore chiusura: ${e.message}")
        }

        handler.postDelayed({
            val intent = packageManager.getLaunchIntentForPackage(SPOTIFY)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (intent == null) {
                EventLog.add("Spotify non trovato")
                finishRestart()
                return@postDelayed
            }
            try {
                startActivity(intent)
                EventLog.add("Spotify riaperto")
            } catch (e: Exception) {
                EventLog.add("Avvio bloccato: ${e.message}")
                finishRestart()
                return@postDelayed
            }
            resumePlayback(attempt = 1)
        }, 400)
    }

    /** Riprova fino a 6 volte (ogni 1 s) a trovare la nuova sessione e a premere play. */
    private fun resumePlayback(attempt: Int) {
        handler.postDelayed({
            val fresh = freshSpotifyController()
            if (fresh != null) {
                attach(listOf(fresh))
                fresh.transportControls.play()
                EventLog.add("Play inviato (tentativo $attempt)")
                finishRestart()
            } else if (attempt < 6) {
                resumePlayback(attempt + 1)
            } else {
                EventLog.add("Nuova sessione Spotify non trovata")
                finishRestart()
            }
        }, 1000)
    }

    private fun finishRestart() {
        lastActionAt = System.currentTimeMillis()
        pending = false
    }
}
