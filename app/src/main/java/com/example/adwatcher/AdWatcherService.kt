package com.example.adwatcher

import android.content.ComponentName
import android.content.Intent
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.view.KeyEvent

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
    private var wl: PowerManager.WakeLock? = null
    private var restartStartedAt = 0L
    private var usedFallback = false
    private var screenOnAtStart = true
    private var lastLoggedId: String? = null

    private val listenerComponent by lazy { ComponentName(this, AdWatcherService::class.java) }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = evaluate(metadata)
    }

    private val sessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { attach(it) }

    override fun onListenerConnected() {
        prefs = Prefs(this)
        EventLog.init(this)
        Stats.init(this)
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
            consecutive = 0        // è arrivato un brano vero: il riavvio è servito
            unmuteIfNeeded()
            return
        }
        when (prefs.mode) {
            Mode.MUTE -> muteNow()
            Mode.RESTART, Mode.FORCE_STOP -> scheduleRestart()
            Mode.SHIZUKU -> if (ShizukuHelper.ready()) {
                scheduleRestart()
            } else {
                EventLog.add("Shizuku non pronto: uso la modalità muta")
                muteNow()
            }
        }
    }

    // ---------- Modalità MUTE ----------
    private fun muteNow() {
        if (muted) return
        try {
            audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
            muted = true
            Stats.record(
                Stats.Ev(System.currentTimeMillis(), Mode.MUTE.name, false, true, 0L,
                    getSystemService(PowerManager::class.java).isInteractive, false)
            )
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
        val pm = getSystemService(PowerManager::class.java)
        restartStartedAt = System.currentTimeMillis()
        usedFallback = false
        screenOnAtStart = pm.isInteractive
        wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "adwatcher:restart").apply { acquire(20_000L) }
        EventLog.add(
            "Pubblicità rilevata (schermo ${if (pm.isInteractive) "acceso" else "spento"}), " +
                "riavvio tra ${prefs.delayMs} ms"
        )
        handler.postDelayed({ restartSpotify() }, prefs.delayMs)
    }

    private fun freshSpotifyController(): MediaController? =
        msm?.getActiveSessions(listenerComponent)?.firstOrNull { it.packageName == SPOTIFY }

    private fun restartViaShizuku() {
        val comp = packageManager.getLaunchIntentForPackage(SPOTIFY)?.component?.flattenToShortString()
        val silent = prefs.silent
        Thread {
            val cmd = "am force-stop $SPOTIFY" + if (!silent && comp != null) "; am start -n '$comp'" else ""
            val ok = ShizukuHelper.run(cmd)
            handler.post {
                if (ok) {
                    if (silent) {
                        EventLog.add("Spotify chiuso (Shizuku): riavvio silenzioso")
                        wakeViaBrowser()
                    } else {
                        EventLog.add("Spotify chiuso e riavviato (Shizuku)")
                    }
                    resumePlayback(attempt = 1)
                } else {
                    EventLog.add("Shizuku: comando fallito")
                    finishRestart(ok = false)
                }
            }
        }.start()
    }

    /** Ultima risorsa del riavvio silenzioso: apre Spotify in primo piano. */
    private fun startSpotifyForeground() {
        val comp = packageManager.getLaunchIntentForPackage(SPOTIFY)?.component?.flattenToShortString() ?: return
        usedFallback = true
        EventLog.add("Riavvio silenzioso non riuscito: apro Spotify in primo piano")
        Thread { ShizukuHelper.run("am start -n '$comp'") }.start()
    }

    private var browser: android.media.browse.MediaBrowser? = null

    /** Ultima risorsa: si collega al servizio media di Spotify, che ne avvia il processo e crea la sessione. */
    private fun wakeViaBrowser() {
        try {
            val svc = packageManager.queryIntentServices(
                Intent(android.service.media.MediaBrowserService.SERVICE_INTERFACE).setPackage(SPOTIFY), 0
            ).firstOrNull()?.serviceInfo
            if (svc == null) {
                EventLog.add("Servizio media di Spotify non trovato")
                return
            }
            browser?.disconnect()
            val b = android.media.browse.MediaBrowser(
                this, ComponentName(svc.packageName, svc.name),
                object : android.media.browse.MediaBrowser.ConnectionCallback() {
                    override fun onConnectionFailed() {
                        EventLog.add("Servizio media di Spotify: connessione rifiutata")
                    }

                    override fun onConnected() {
                        EventLog.add("Collegato al servizio media di Spotify")
                        browser?.sessionToken?.let {
                            MediaController(this@AdWatcherService, it).transportControls.play()
                        }
                    }
                }, null
            )
            browser = b
            b.connect()
        } catch (e: Exception) {
            EventLog.add("Errore MediaBrowser: ${e.message}")
        }
    }

    private fun restartSpotify() {
        if (prefs.mode == Mode.SHIZUKU) {
            restartViaShizuku()
            return
        }
        if (prefs.mode == Mode.FORCE_STOP) {
            val acc = AdAccessibilityService.instance
            if (acc == null) {
                EventLog.add("Servizio di accessibilità non attivo")
                finishRestart()
                return
            }
            acc.forceStopSpotify { ok ->
                if (ok) {
                    EventLog.add("Spotify chiuso con arresto forzato")
                    launchSpotify()
                } else {
                    finishRestart(ok = false)
                }
            }
            return
        }
        try {
            controller?.transportControls?.stop()
        } catch (e: Exception) {
            EventLog.add("Errore chiusura: ${e.message}")
        }
        handler.postDelayed({ launchSpotify() }, 400)
    }

    private fun launchSpotify() {
        val intent = packageManager.getLaunchIntentForPackage(SPOTIFY)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent == null) {
            EventLog.add("Spotify non trovato")
            finishRestart()
            return
        }
        try {
            startActivity(intent)
            EventLog.add("Spotify riaperto")
        } catch (e: Exception) {
            EventLog.add("Avvio bloccato: ${e.message}")
            finishRestart()
            return
        }
        resumePlayback(attempt = 1)
    }

    /** Cerca la nuova sessione ogni 300 ms (max ~8 s), preme play e verifica che parta davvero. */
    private fun resumePlayback(attempt: Int) {
        handler.postDelayed({
            val fresh = freshSpotifyController()
            if (fresh != null) {
                attach(listOf(fresh))
                fresh.transportControls.play()
                EventLog.add("Play inviato (tentativo $attempt)")
                verifyPlaying(fresh, 1)
            } else if (attempt < 26) {
                if (prefs.mode == Mode.SHIZUKU) {
                    if (!prefs.silent && attempt == 8) wakeViaBrowser()
                    if (prefs.silent && attempt == 4) {
                        Thread { ShizukuHelper.run("cmd media_session dispatch play") }.start()
                    }
                    if (prefs.silent && attempt == (prefs.fallbackMs / 300L).toInt().coerceIn(6, 20)) startSpotifyForeground()
                }
                resumePlayback(attempt + 1)
            } else {
                sendPlayKey()
                EventLog.add("Nessuna sessione trovata: inviato tasto play")
                finishRestart(ok = false)
            }
        }, if (attempt == 1) 400L else 300L)
    }

    /** Se Spotify non sta riproducendo dopo 800 ms, rimanda play (max 4 volte). */
    private fun verifyPlaying(c: MediaController, n: Int) {
        handler.postDelayed({
            val st = c.playbackState?.state
            val playing = st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING
            if (playing || n >= 4) {
                finishRestart(ok = playing)
            } else {
                c.transportControls.play()
                EventLog.add("Play rinviato ($n)")
                verifyPlaying(c, n + 1)
            }
        }, 800)
    }

    private fun sendPlayKey() {
        audio?.let {
            it.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
            it.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY))
        }
    }

    private fun finishRestart(ok: Boolean = true) {
        // dopo un fallimento si può riprovare dopo 3 s invece di 15
        lastActionAt = System.currentTimeMillis() - if (ok) 0L else COOLDOWN_MS - 3_000L
        pending = false
        if (restartStartedAt != 0L) {
            val now = System.currentTimeMillis()
            Stats.record(Stats.Ev(now, prefs.mode.name, prefs.silent, ok, now - restartStartedAt, screenOnAtStart, usedFallback))
            restartStartedAt = 0L
            Tuner.apply(this)
        }
        wl?.let { if (it.isHeld) it.release() }
        wl = null
    }
}
