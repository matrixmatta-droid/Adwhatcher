package com.example.adwatcher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat

object Alerts {
    private const val CH = "alerts"
    private const val ID_SHIZUKU = 2
    private const val ID_LISTENER = 3
    private const val ID_INFO = 4
    private const val REPEAT_MS = 30 * 60_000L
    private val lastPosted = mutableMapOf<Int, Long>()

    private fun nm(ctx: Context) = ctx.getSystemService(NotificationManager::class.java)

    private fun post(ctx: Context, id: Int, title: String, text: String, intent: Intent?) {
        val now = System.currentTimeMillis()
        if (now - (lastPosted[id] ?: 0L) < REPEAT_MS) return
        lastPosted[id] = now
        nm(ctx).createNotificationChannel(NotificationChannel(CH, "Avvisi", NotificationManager.IMPORTANCE_HIGH))
        val pi = PendingIntent.getActivity(
            ctx, id, intent ?: Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(ctx, CH)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        nm(ctx).notify(id, n)
    }

    private fun clear(ctx: Context, id: Int) {
        lastPosted.remove(id)
        nm(ctx).cancel(id)
    }

    fun info(ctx: Context, title: String, text: String) = post(ctx, ID_INFO, title, text, null)

    /** Controllo periodico (ogni minuto, dal servizio persistente e dopo l'avvio del telefono). */
    fun check(ctx: Context) {
        try {
            val p = Prefs(ctx)
            if (!p.enabled) {
                clear(ctx, ID_SHIZUKU); clear(ctx, ID_LISTENER)
                return
            }
            if (p.mode == Mode.SHIZUKU && !ShizukuHelper.ready()) {
                val open = ctx.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                post(
                    ctx, ID_SHIZUKU, "Shizuku non è attivo",
                    "Forse il telefono si è riavviato. Tocca per aprire Shizuku e premere Avvia: " +
                        "finché non lo fai le pubblicità vengono solo silenziate.",
                    open
                )
            } else {
                clear(ctx, ID_SHIZUKU)
            }
            if (!NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)) {
                post(
                    ctx, ID_LISTENER, "Accesso alle notifiche disattivato",
                    "Ad Watcher non vede più le pubblicità. Tocca per riattivarlo.",
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                )
            } else {
                clear(ctx, ID_LISTENER)
            }
        } catch (e: Exception) {
            EventLog.add("Controllo avvisi: ${e.message}")
        }
    }
}
