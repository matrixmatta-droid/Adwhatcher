package com.example.adwatcher

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        EventLog.init(this)
        Stats.init(this)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        setContent { AdWatcherTheme { Root() } }
    }
}

// ---------------------------------------------------------------- tema

private val LightColors = lightColorScheme(
    primary = Color(0xFF5B4BDB), onPrimary = Color.White,
    primaryContainer = Color(0xFFE6E2FF), onPrimaryContainer = Color(0xFF1A1250),
    secondary = Color(0xFF00A383), tertiary = Color(0xFFE67A2E),
    background = Color(0xFFF6F5FB), surface = Color.White, surfaceVariant = Color(0xFFEDEBF7),
    onSurface = Color(0xFF1B1B26), onSurfaceVariant = Color(0xFF5E5C70), outline = Color(0xFFC9C6DA),
    error = Color(0xFFD64545), errorContainer = Color(0xFFFFE3E0)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFA9A0FF), onPrimary = Color(0xFF1C1560),
    primaryContainer = Color(0xFF2E2873), onPrimaryContainer = Color(0xFFE6E2FF),
    secondary = Color(0xFF4FE3C1), tertiary = Color(0xFFFFB085),
    background = Color(0xFF0E0F14), surface = Color(0xFF181A22), surfaceVariant = Color(0xFF232634),
    onSurface = Color(0xFFE9E8F2), onSurfaceVariant = Color(0xFFA9A7BC), outline = Color(0xFF3A3D50),
    error = Color(0xFFFF8A80), errorContainer = Color(0xFF4A1F1F)
)

@Composable
private fun AdWatcherTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content
    )
}

// ---------------------------------------------------------------- helper di stato

private fun listenerOn(ctx: Context) =
    NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

private fun accessibilityOn(ctx: Context): Boolean {
    val s = Settings.Secure.getString(
        ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
    return s.contains(ctx.packageName)
}

private fun shizukuStatus(ctx: Context): String {
    val installed = try {
        ctx.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0); true
    } catch (_: Exception) { false }
    return when {
        !installed -> "non installato"
        !ShizukuHelper.running() -> "non attivo"
        !ShizukuHelper.granted() -> "manca l'autorizzazione"
        else -> "pronto ✅"
    }
}

// ---------------------------------------------------------------- componenti

@Composable
private fun SectionTitle(text: String) {
    Text(
        text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
    )
}

@Composable
private fun Pill(text: String, ok: Boolean) {
    val c = if (ok) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(c.copy(alpha = 0.16f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(c))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun AppCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun StatTile(value: String, label: String, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.18f)).padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text(label, fontSize = 12.sp, color = Color.White.copy(alpha = 0.85f))
    }
}

@Composable
private fun BigButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(54.dp),
        shape = RoundedCornerShape(18.dp)
    ) { Text(text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun ModeCard(
    emoji: String, title: String, desc: String, badge: String?, selected: Boolean, onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) cs.primaryContainer else cs.surface)
            .border(
                BorderStroke(if (selected) 2.dp else 1.dp, if (selected) cs.primary else cs.outline),
                RoundedCornerShape(20.dp)
            )
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(emoji, fontSize = 28.sp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                if (badge != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        badge, fontSize = 11.sp, color = cs.secondary, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(50))
                            .background(cs.secondary.copy(alpha = 0.15f))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            Text(desc, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
        if (selected) {
            Spacer(Modifier.width(8.dp))
            Text("✓", color = cs.primary, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        }
    }
}

@Composable
private fun SetupRow(title: String, ok: Boolean, status: String, actions: @Composable RowScope.() -> Unit = {}) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), fontWeight = FontWeight.Medium)
            Pill(status, ok)
        }
        if (!ok) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = actions)
    }
}

private data class ModeInfo(val mode: Mode, val emoji: String, val title: String, val desc: String, val badge: String?)

private val MODES = listOf(
    ModeInfo(Mode.SHIZUKU, "⚡", "Shizuku",
        "Chiude e riavvia Spotify in background. Funziona anche a schermo bloccato.", "Consigliata"),
    ModeInfo(Mode.FORCE_STOP, "👆", "Arresto forzato",
        "Preme \"Forza arresto\" al posto tuo. Serve lo schermo acceso e sbloccato.", null),
    ModeInfo(Mode.RESTART, "🔄", "Riavvio semplice",
        "Ferma e riapre Spotify. Spesso la pubblicità resta.", null),
    ModeInfo(Mode.MUTE, "🔇", "Muta l'audio",
        "Silenzia durante la pubblicità. Molto affidabile, ma l'annuncio dura comunque.", null)
)

// ---------------------------------------------------------------- navigazione

@Composable
private fun Root() {
    var tab by remember { mutableIntStateOf(0) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0, onClick = { tab = 0 },
                    icon = { Text("🎛️", fontSize = 22.sp) }, label = { Text("Modalità") }
                )
                NavigationBarItem(
                    selected = tab == 1, onClick = { tab = 1 },
                    icon = { Text("📝", fontSize = 22.sp) }, label = { Text("Prompt") }
                )
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad)) { if (tab == 0) ModesPage() else PromptPage() }
    }
}

// ---------------------------------------------------------------- pagina 1: modalità

@Composable
private fun ModesPage() {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var enabled by remember { mutableStateOf(prefs.enabled) }
    var mode by remember { mutableStateOf(prefs.mode) }
    var delayMs by remember { mutableFloatStateOf(prefs.delayMs.toFloat()) }
    var silent by remember { mutableStateOf(prefs.silent) }
    var learning by remember { mutableStateOf(prefs.learning) }
    var listenerOk by remember { mutableStateOf(listenerOn(ctx)) }
    var overlayOk by remember { mutableStateOf(Settings.canDrawOverlays(ctx)) }
    var accOk by remember { mutableStateOf(accessibilityOn(ctx)) }
    var shz by remember { mutableStateOf(shizukuStatus(ctx)) }
    var showLog by remember { mutableStateOf(false) }
    val log by EventLog.lines.collectAsState()
    val tick by Stats.tick.collectAsState()

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        listenerOk = listenerOn(ctx)
        overlayOk = Settings.canDrawOverlays(ctx)
        accOk = accessibilityOn(ctx)
        shz = shizukuStatus(ctx)
        if (prefs.enabled) KeepAliveService.start(ctx) else KeepAliveService.stop(ctx)
        enabled = prefs.enabled
        silent = prefs.silent        // l'apprendimento può averlo cambiato
    }

    val shzOk = shz == "pronto ✅"
    val ready = listenerOk && (mode != Mode.SHIZUKU || shzOk) && (mode != Mode.FORCE_STOP || accOk)
    val sum = remember(tick) { Stats.summary() }
    val modeName = MODES.first { it.mode == mode }.title

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // ---- hero
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF5B4BDB), Color(0xFF8E6CF0), Color(0xFF00A383))))
                .padding(20.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Ad Watcher", color = Color.White.copy(alpha = 0.85f), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(
                    when {
                        !enabled -> "In pausa"
                        !ready -> "Configurazione incompleta"
                        else -> "Protezione attiva"
                    },
                    color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold
                )
                Text(
                    when {
                        !enabled -> "Tocca il pulsante per iniziare"
                        !listenerOk -> "Manca l'accesso alle notifiche"
                        mode == Mode.SHIZUKU && !shzOk -> "Shizuku: $shz"
                        mode == Mode.FORCE_STOP && !accOk -> "Manca il servizio di accessibilità"
                        else -> "Modalità: $modeName"
                    },
                    color = Color.White.copy(alpha = 0.9f), fontSize = 14.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile("${sum.ok}", "Gestite", Modifier.weight(1f))
                    StatTile(if (sum.last == 0) "–" else "${sum.rate}%", "Affidabilità", Modifier.weight(1f))
                    StatTile(
                        if (sum.medianMs > 0) String.format("%.1f s", sum.medianMs / 1000.0) else "–",
                        "Tempo medio", Modifier.weight(1f)
                    )
                }
                Button(
                    onClick = {
                        val v = !enabled
                        enabled = v
                        prefs.enabled = v
                        if (v) KeepAliveService.start(ctx) else KeepAliveService.stop(ctx)
                        EventLog.add(if (v) "Monitoraggio attivato" else "Monitoraggio disattivato")
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF3B2FB0)),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth().height(54.dp)
                ) {
                    Text(if (enabled) "Metti in pausa" else "Attiva protezione", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // ---- modalità
        SectionTitle("Modalità")
        MODES.forEach { m ->
            ModeCard(m.emoji, m.title, m.desc, m.badge, mode == m.mode) {
                mode = m.mode
                prefs.mode = m.mode
            }
        }

        if (mode == Mode.SHIZUKU) {
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Riavvio silenzioso", fontWeight = FontWeight.Bold)
                        Text(
                            "Riapre Spotify in background, senza portarlo davanti all'app che stai usando.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = silent, onCheckedChange = { silent = it; prefs.silent = it })
                }
            }
        }

        if (mode != Mode.MUTE) {
            AppCard {
                Text("Ritardo prima dell'azione: ${delayMs.toInt()} ms", fontWeight = FontWeight.Bold)
                Slider(
                    value = delayMs, onValueChange = { delayMs = it },
                    onValueChangeFinished = { prefs.delayMs = delayMs.toLong() },
                    valueRange = 0f..3000f
                )
            }
        }

        // ---- configurazione
        SectionTitle("Configurazione")
        AppCard {
            SetupRow("Accesso alle notifiche", listenerOk, if (listenerOk) "Attivo" else "Da attivare") {
                FilledTonalButton(
                    onClick = { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
                    shape = RoundedCornerShape(14.dp)
                ) { Text("Apri impostazioni") }
            }
            if (!listenerOk) {
                Text(
                    "Se la voce è grigia: Impostazioni → App → Ad Watcher → ⋮ → Consenti impostazioni con restrizioni.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (mode == Mode.SHIZUKU) {
                SetupRow("Shizuku", shzOk, shz) {
                    FilledTonalButton(
                        onClick = {
                            ctx.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                                ?.let { ctx.startActivity(it) }
                        },
                        shape = RoundedCornerShape(14.dp)
                    ) { Text("Apri Shizuku") }
                    OutlinedButton(
                        onClick = { ShizukuHelper.requestPermission() },
                        shape = RoundedCornerShape(14.dp)
                    ) { Text("Autorizza") }
                }
            }
            if (mode == Mode.FORCE_STOP) {
                SetupRow("Servizio di accessibilità", accOk, if (accOk) "Attivo" else "Da attivare") {
                    FilledTonalButton(
                        onClick = { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                        shape = RoundedCornerShape(14.dp)
                    ) { Text("Apri impostazioni") }
                }
            }
            if (mode == Mode.RESTART || mode == Mode.FORCE_STOP) {
                SetupRow("Mostra sopra altre app", overlayOk, if (overlayOk) "Attivo" else "Da attivare") {
                    FilledTonalButton(
                        onClick = {
                            ctx.startActivity(
                                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))
                            )
                        },
                        shape = RoundedCornerShape(14.dp)
                    ) { Text("Concedi") }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Risparmio batteria", Modifier.weight(1f), fontWeight = FontWeight.Medium)
                OutlinedButton(
                    onClick = { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) },
                    shape = RoundedCornerShape(14.dp)
                ) { Text("Apri") }
            }
        }

        // ---- apprendimento
        SectionTitle("Apprendimento")
        AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Regolazione automatica", fontWeight = FontWeight.Bold)
                    Text(
                        "L'app registra ogni tentativo e regola da sola i tempi. Funziona solo sul telefono.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = learning, onCheckedChange = { learning = it; prefs.learning = it })
            }
            Text(
                "Tentativi: ${sum.total} · riusciti: ${sum.ok} · piano B: ${sum.fallbacks}",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                "Attesa prima del piano B: ${prefs.fallbackMs} ms",
                style = MaterialTheme.typography.bodySmall
            )
            TextButton(onClick = { Stats.clear(); prefs.fallbackMs = 3600L }) { Text("Azzera dati appresi") }
        }

        // ---- log
        AppCard {
            Row(
                Modifier.fillMaxWidth().clickable { showLog = !showLog },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Log eventi (${log.size})", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                Text(if (showLog) "▲" else "▼")
            }
            if (showLog) {
                log.take(40).forEach {
                    Text(it, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
                TextButton(onClick = { EventLog.clear() }) { Text("Cancella log") }
            }
        }

        // ---- avviso
        Text(
            "⚠️ Prototipo sperimentale, non affiliato a Spotify. Aggirare le pubblicità può violare i Termini " +
                "di Servizio di Spotify e comportare limitazioni o sospensione dell'account. Uso a tuo rischio.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
    }
}

// ---------------------------------------------------------------- pagina 2: prompt

@Composable
private fun PromptPage() {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var includeTitles by remember { mutableStateOf(prefs.includeTitles) }
    var refresh by remember { mutableIntStateOf(0) }
    val tick by Stats.tick.collectAsState()
    val log by EventLog.lines.collectAsState()
    val text = remember(tick, log, includeTitles, refresh) { PromptBuilder.build(ctx, includeTitles) }

    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) {
            try {
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
                Toast.makeText(ctx, "File salvato", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(ctx, "Salvataggio non riuscito", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF00A383), Color(0xFF5B4BDB))))
                .padding(20.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Prompt per Claude", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Un report già pronto con versione, impostazioni, statistiche e log. " +
                        "Caricalo in chat per far migliorare l'app con dati veri.",
                    color = Color.White.copy(alpha = 0.92f), fontSize = 14.sp
                )
            }
        }

        AppCard {
            Text("Come si usa", fontWeight = FontWeight.Bold)
            Text("1. Copia il prompt o salvalo come file .txt.", style = MaterialTheme.typography.bodyMedium)
            Text("2. Incollalo (o caricalo) in una chat con Claude.", style = MaterialTheme.typography.bodyMedium)
            Text("3. Applica le modifiche che ti propone e aggiorna l'app.", style = MaterialTheme.typography.bodyMedium)
        }

        BigButton("Copia prompt", {
            val cm = ctx.getSystemService(ClipboardManager::class.java)
            cm.setPrimaryClip(ClipData.newPlainText("Ad Watcher prompt", text))
            Toast.makeText(ctx, "Copiato", Toast.LENGTH_SHORT).show()
        })

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTonalButton(
                onClick = {
                    val i = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "Ad Watcher – prompt")
                        putExtra(Intent.EXTRA_TEXT, text)
                    }
                    ctx.startActivity(Intent.createChooser(i, "Condividi prompt"))
                },
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(16.dp)
            ) { Text("Condividi") }
            FilledTonalButton(
                onClick = { saver.launch("AdWatcher-prompt.txt") },
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(16.dp)
            ) { Text("Salva file") }
            OutlinedButton(
                onClick = { refresh++ },
                modifier = Modifier.height(48.dp),
                shape = RoundedCornerShape(16.dp)
            ) { Text("↻") }
        }

        AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Includi i titoli dei brani", fontWeight = FontWeight.Bold)
                    Text(
                        "Spenta: titoli e artisti dei brani vengono nascosti nel log. Le pubblicità restano visibili.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = includeTitles, onCheckedChange = { includeTitles = it; prefs.includeTitles = it })
            }
        }

        SectionTitle("Anteprima")
        AppCard {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                SelectionContainer {
                    Text(text, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}
