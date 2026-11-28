package com.example.adwatcher

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        setContent { MaterialTheme { Surface { MainScreen() } } }
    }
}

private fun listenerOn(ctx: Context) =
    NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

private fun shizukuStatus(ctx: Context): String {
    val installed = try {
        ctx.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0); true
    } catch (_: Exception) { false }
    return when {
        !installed -> "non installato"
        !ShizukuHelper.running() -> "installato ma non attivo"
        !ShizukuHelper.granted() -> "attivo, manca l'autorizzazione"
        else -> "pronto ✅"
    }
}

private fun accessibilityOn(ctx: Context): Boolean {
    val s = Settings.Secure.getString(
        ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
    return s.contains(ctx.packageName)
}

@Composable
fun MainScreen() {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var enabled by remember { mutableStateOf(prefs.enabled) }
    var delayMs by remember { mutableFloatStateOf(prefs.delayMs.toFloat()) }
    var mode by remember { mutableStateOf(prefs.mode) }
    var listenerOk by remember { mutableStateOf(listenerOn(ctx)) }
    var overlayOk by remember { mutableStateOf(Settings.canDrawOverlays(ctx)) }
    var accOk by remember { mutableStateOf(accessibilityOn(ctx)) }
    var shz by remember { mutableStateOf(shizukuStatus(ctx)) }
    val log by EventLog.lines.collectAsState()

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        listenerOk = listenerOn(ctx)
        overlayOk = Settings.canDrawOverlays(ctx)
        accOk = accessibilityOn(ctx)
        shz = shizukuStatus(ctx)
        if (prefs.enabled) KeepAliveService.start(ctx) else KeepAliveService.stop(ctx)
        enabled = prefs.enabled   // il servizio può averlo spento da solo (anti-loop)
    }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Card(colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer)) {
            Text(
                "⚠️ Prototipo sperimentale, non affiliato a Spotify. Aggirare le pubblicità " +
                    "può violare i Termini di Servizio di Spotify e comportare limitazioni o " +
                    "sospensione dell'account. Usalo a tuo rischio, solo a scopo di test.",
                Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall
            )
        }

        Text(
            "Stato servizio: " + if (listenerOk) "✅ attivo" else "❌ permesso mancante",
            style = MaterialTheme.typography.titleMedium
        )

        if (!listenerOk) {
            Button(onClick = {
                ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }) { Text("Concedi accesso alle notifiche") }
            Text(
                "Se la voce è grigia: Impostazioni → App → Ad Watcher → ⋮ → " +
                    "Consenti impostazioni con restrizioni.",
                style = MaterialTheme.typography.bodySmall
            )
        }

        if ((mode == Mode.RESTART || mode == Mode.FORCE_STOP) && !overlayOk) {
            Button(onClick = {
                ctx.startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${ctx.packageName}"))
                )
            }) { Text("Concedi 'Mostra sopra altre app'") }
        }

        if (mode == Mode.SHIZUKU) {
            Text("Shizuku: $shz", style = MaterialTheme.typography.titleSmall)
            if (shz != "pronto ✅") {
                Button(onClick = {
                    ctx.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                        ?.let { ctx.startActivity(it) }
                }) { Text("Apri Shizuku") }
                OutlinedButton(onClick = { ShizukuHelper.requestPermission() }) {
                    Text("Autorizza Ad Watcher")
                }
            }
        }

        if (mode == Mode.FORCE_STOP && !accOk) {
            Button(onClick = {
                ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }) { Text("Attiva servizio di accessibilità") }
            Text(
                "Impostazioni → Accessibilità → App installate → Ad Watcher → ON.",
                style = MaterialTheme.typography.bodySmall
            )
        }

        OutlinedButton(onClick = {
            ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }) { Text("Escludi dal risparmio batteria") }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Monitoraggio ON/OFF", Modifier.weight(1f))
            Switch(checked = enabled, onCheckedChange = {
                enabled = it; prefs.enabled = it
                if (it) KeepAliveService.start(ctx) else KeepAliveService.stop(ctx)
                EventLog.add(if (it) "Monitoraggio attivato" else "Monitoraggio disattivato")
            })
        }

        Text("Modalità", style = MaterialTheme.typography.titleSmall)
        listOf(
            Mode.SHIZUKU to "Shizuku (anche a schermo bloccato)",
            Mode.FORCE_STOP to "Arresto forzato (come a mano)",
            Mode.RESTART to "Riavvio semplice",
            Mode.MUTE to "Muta l'audio"
        ).forEach { (m, label) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = mode == m, onClick = { mode = m; prefs.mode = m })
                Text(label)
            }
        }

        if (mode != Mode.MUTE) {
            Text("Ritardo prima del riavvio: ${delayMs.toInt()} ms")
            Slider(
                value = delayMs, onValueChange = { delayMs = it },
                onValueChangeFinished = { prefs.delayMs = delayMs.toLong() },
                valueRange = 0f..3000f
            )
        }

        Text("Log eventi", style = MaterialTheme.typography.titleSmall)
        LazyColumn(Modifier.weight(1f)) {
            items(log) { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
