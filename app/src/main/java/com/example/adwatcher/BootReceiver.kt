package com.example.adwatcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Dopo il riavvio riattiva il servizio persistente, che poi controlla Shizuku e avvisa. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED && Prefs(ctx).enabled) {
            KeepAliveService.start(ctx)
        }
    }
}
