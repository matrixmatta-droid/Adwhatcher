package com.example.adwatcher

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import java.text.SimpleDateFormat
import java.util.Locale

object PromptBuilder {

    private fun redact(line: String, include: Boolean): String {
        if (include || !line.contains("spotify:track:")) return line
        val i = line.indexOf(" | title=")
        return if (i >= 0) line.substring(0, i) + " | (titolo e artista nascosti)" else line
    }

    fun build(ctx: Context, includeTitles: Boolean): String {
        val p = Prefs(ctx)
        val s = Stats.summary()
        val ver = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (_: Exception) { "?" }
        val df = SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault())
        val listener = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
        val sb = StringBuilder()

        sb.appendLine("Sto sviluppando \"Ad Watcher\", un'app Android personale (Kotlin + Jetpack Compose) che rileva le pubblicità di Spotify tramite MediaSession/NotificationListener e riavvia Spotify (con Shizuku: am force-stop) per saltarle.")
        sb.appendLine("Ti allego i dati raccolti dall'app. Analizzali e aiutami a migliorarla.")
        sb.appendLine()
        sb.appendLine("## DISPOSITIVO E VERSIONE")
        sb.appendLine("App: Ad Watcher $ver")
        sb.appendLine("Telefono: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        sb.appendLine()
        sb.appendLine("## IMPOSTAZIONI")
        sb.appendLine("Monitoraggio: ${if (p.enabled) "ON" else "OFF"}")
        sb.appendLine("Modalità: ${p.mode.name}")
        sb.appendLine("Riavvio silenzioso: ${p.silent}")
        sb.appendLine("Ritardo: ${p.delayMs} ms")
        sb.appendLine("Attesa piano B (appresa): ${p.fallbackMs} ms")
        sb.appendLine("Apprendimento automatico: ${p.learning}")
        sb.appendLine()
        sb.appendLine("## STATO")
        sb.appendLine("Shizuku attivo: ${ShizukuHelper.running()}, autorizzato: ${ShizukuHelper.granted()}")
        sb.appendLine("Accesso notifiche: $listener")
        sb.appendLine("Mostra sopra altre app: ${Settings.canDrawOverlays(ctx)}")
        sb.appendLine()
        sb.appendLine("## STATISTICHE")
        sb.appendLine("Tentativi: ${s.total}, riusciti: ${s.ok}, falliti: ${s.fail}")
        sb.appendLine("Affidabilità ultimi ${s.last}: ${s.rate}%")
        sb.appendLine("Tempo mediano dei successi: ${s.medianMs} ms")
        sb.appendLine("Volte in cui è servito il piano B (Spotify aperto in primo piano): ${s.fallbacks}")
        sb.appendLine()
        sb.appendLine("Ultimi 15 tentativi (ora | modalità | silenzioso | esito | durata ms | schermo | piano B):")
        Stats.events().takeLast(15).reversed().forEach {
            sb.appendLine(
                "${df.format(it.t)} | ${it.mode} | ${it.silent} | ${if (it.ok) "OK" else "FALLITO"} | ${it.ms} | " +
                    "${if (it.screenOn) "acceso" else "spento"} | ${it.fallback}"
            )
        }
        sb.appendLine()
        sb.appendLine("## LOG (più recente in alto)")
        EventLog.lines.value.take(60).forEach { sb.appendLine(redact(it, includeTitles)) }
        sb.appendLine()
        sb.appendLine("## COSA TI CHIEDO")
        sb.appendLine("1) Dai dati e dal log, cosa fallisce o è lento? Indica la causa più probabile.")
        sb.appendLine("2) Proponi modifiche concrete al codice (file e funzioni) per renderla più affidabile e veloce.")
        sb.appendLine("3) Dimmi se le regole di auto-apprendimento (Tuner) vanno cambiate e se serve registrare altri dati.")
        sb.appendLine("Se ti servono i file sorgente, dimmi quali e te li incollo.")
        return sb.toString()
    }
}
