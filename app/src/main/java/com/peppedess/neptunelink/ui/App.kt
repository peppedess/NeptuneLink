package com.peppedess.neptunelink.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.peppedess.neptunelink.BuildConfig
import com.peppedess.neptunelink.GcodeFile
import com.peppedess.neptunelink.MainViewModel
import com.peppedess.neptunelink.Notifications
import com.peppedess.neptunelink.PrinterStatus
import com.peppedess.neptunelink.Task
import com.peppedess.neptunelink.UiState

@Composable
fun App(vm: MainViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(ui.toast) {
        ui.toast?.let { snack.showSnackbar(it); vm.toastShown() }
    }

    if (ui.host == null) SetupScreen(ui, vm, snack) else Dashboard(ui, vm, snack)

    ui.task?.let { TaskDialog(it, onClose = vm::dismissTask) }
    ui.offer?.let { o ->
        AlertDialog(
            onDismissRequest = vm::dismissOffer,
            title = { Text("Stampare ora?") },
            text = { Text("${o.name} è sulla stampante.") },
            confirmButton = { Button(onClick = { vm.dismissOffer(); vm.print(o.name) }) { Text("Stampa") } },
            dismissButton = { TextButton(onClick = vm::dismissOffer) { Text("Più tardi") } },
        )
    }
}

// =====================================================================================
// Primo avvio: trova la stampante o configura una XIAO nuova
// =====================================================================================
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SetupScreen(ui: UiState, vm: MainViewModel, snack: SnackbarHostState) {
    var showWifi by rememberSaveable { mutableStateOf(false) }
    var showManual by rememberSaveable { mutableStateOf(false) }
    Scaffold(snackbarHost = { SnackbarHost(snack) }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).padding(24.dp).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        ) {
            if (ui.searching) {
                LoadingIndicator(Modifier.size(96.dp))
                Text("Cerco la stampante in rete…", style = MaterialTheme.typography.titleMedium)
            } else {
                Box(
                    Modifier.size(96.dp).clip(MaterialShapes.Cookie9Sided.toShape())
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Wifi, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer) }
                Text("Nessuna stampante trovata", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "Accendi la stampante con la XIAO collegata e assicurati che il telefono sia sul Wi-Fi di casa.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = { vm.search() }, enabled = !ui.searching, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                Icon(Icons.Rounded.Search, null); Spacer(Modifier.width(8.dp)); Text("Cerca di nuovo")
            }
            FilledTonalButton(onClick = { showWifi = true }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                Icon(Icons.Rounded.Wifi, null); Spacer(Modifier.width(8.dp)); Text("Configura una XIAO nuova")
            }
            TextButton(onClick = { showManual = true }) { Text("Inserisci l'indirizzo a mano") }
        }
    }
    if (showWifi) WifiDialog(onDismiss = { showWifi = false }) { s, p -> showWifi = false; vm.provision(s, p) }
    if (showManual) ManualHostDialog(onDismiss = { showManual = false }) { showManual = false; vm.setHost(it) }
}

@Composable
private fun WifiDialog(onDismiss: () -> Unit, onOk: (String, String) -> Unit) {
    var ssid by rememberSaveable { mutableStateOf("") }
    var pass by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Wi-Fi di casa") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Il telefono si collega da solo alla XIAO (rete \"NeptuneLink\") e le passa questi dati. Serve una rete a 2,4 GHz.",
                    style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(ssid, { ssid = it }, label = { Text("Nome rete") }, singleLine = true)
                OutlinedTextField(
                    pass, { pass = it }, label = { Text("Password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
            }
        },
        confirmButton = { Button(onClick = { onOk(ssid.trim(), pass) }, enabled = ssid.isNotBlank()) { Text("Configura") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
    )
}

@Composable
private fun ManualHostDialog(onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var h by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Indirizzo della XIAO") },
        text = {
            OutlinedTextField(h, { h = it }, label = { Text("es. 192.168.1.50") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        },
        confirmButton = { Button(onClick = { onOk(h) }, enabled = h.isNotBlank()) { Text("Collega") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
    )
}

// =====================================================================================
// Schermata principale
// =====================================================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Dashboard(ui: UiState, vm: MainViewModel, snack: SnackbarHostState) {
    val s = ui.status
    var settings by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? -> uri?.let { vm.upload(it) } }
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Neptune 3 Pro", fontWeight = FontWeight.SemiBold)
                        Text(stateLabel(ui), style = MaterialTheme.typography.labelMedium, color = stateColor(ui))
                    }
                },
                actions = {
                    if (ui.update?.firmwareNewer == true || ui.update?.appNewer == true) {
                        IconButton(onClick = { settings = true }) { Icon(Icons.Rounded.SystemUpdate, "Aggiornamenti", tint = MaterialTheme.colorScheme.primary) }
                    }
                    IconButton(onClick = { settings = true }) { Icon(Icons.Rounded.Settings, "Impostazioni") }
                },
                scrollBehavior = scroll,
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { picker.launch(arrayOf("*/*")) },
                icon = { Icon(Icons.Rounded.Add, null) },
                text = { Text("Carica G-code") },
            )
        },
    ) { pad ->
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 8.dp, bottom = pad.calculateBottomPadding() + 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { JobCard(ui, vm) }
            item { TempCard(s, vm) }
            item {
                Text("File sulla stampante", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp, start = 4.dp))
            }
            if (ui.files.files.isEmpty()) item {
                Text("Nessun file. Usa \"Carica G-code\" oppure Condividi → NeptuneLink da qualsiasi app.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 4.dp))
            }
            items(ui.files.files.sortedByDescending { it.t }, key = { it.name }) { f -> FileRow(f, s, vm) }
            if (ui.files.total > 0) item {
                val pct = (ui.files.used * 100 / ui.files.total).toInt()
                Text("Memoria: $pct% usata (${mb(ui.files.used)} di ${mb(ui.files.total)}, file compressi)",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp))
            }
            item { ControlsCard(ui, vm) }
        }
    }

    if (settings) SettingsSheet(ui, vm) { settings = false }
}

private fun stateLabel(ui: UiState) = when {
    !ui.reachable -> "XIAO non raggiungibile"
    ui.status.state == "offline" -> "Stampante non collegata alla XIAO"
    ui.status.printing -> "In stampa · ${ui.status.progress.toInt()}%"
    ui.status.paused -> "In pausa"
    else -> "Pronta"
}

@Composable
private fun stateColor(ui: UiState): Color = when {
    !ui.reachable || ui.status.state == "offline" -> MaterialTheme.colorScheme.error
    ui.status.paused -> MaterialTheme.colorScheme.tertiary
    else -> MaterialTheme.colorScheme.primary
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun JobCard(ui: UiState, vm: MainViewModel) {
    val s = ui.status
    var confirmCancel by remember { mutableStateOf(false) }
    val container by animateColorAsState(
        if (s.active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh, label = "c"
    )
    Card(colors = CardDefaults.cardColors(containerColor = container), shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusBlob(ui)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (s.active) s.file else stateLabel(ui),
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    if (s.active) Text(
                        "${Notifications.fmtTime(s.elapsed)} trascorsi" + if (s.remaining >= 0) " · mancano ~${Notifications.fmtTime(s.remaining)}" else "",
                        style = MaterialTheme.typography.bodyMedium,
                    ) else if (ui.reachable && s.state == "idle") Text("Scegli un file qui sotto per stampare", style = MaterialTheme.typography.bodyMedium)
                    else if (!ui.reachable) Text("Controlla che la XIAO sia accesa e sul Wi-Fi", style = MaterialTheme.typography.bodyMedium)
                    else Text("Collega la XIAO alla porta USB-C della stampante e accendila", style = MaterialTheme.typography.bodyMedium)
                }
            }
            AnimatedVisibility(s.active) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val p by animateFloatAsState(s.progress / 100f, label = "p")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LinearWavyProgressIndicator(progress = { p }, modifier = Modifier.weight(1f).height(14.dp))
                        Spacer(Modifier.width(12.dp))
                        Text("${s.progress.toInt()}%", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (s.paused) Button(onClick = vm::resume, Modifier.weight(1f)) { Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Riprendi") }
                        else FilledTonalButton(onClick = vm::pause, Modifier.weight(1f)) { Icon(Icons.Rounded.Pause, null); Spacer(Modifier.width(6.dp)); Text("Pausa") }
                        OutlinedButton(onClick = { confirmCancel = true }, Modifier.weight(1f)) { Icon(Icons.Rounded.Close, null); Spacer(Modifier.width(6.dp)); Text("Annulla") }
                    }
                }
            }
        }
    }
    if (confirmCancel) AlertDialog(
        onDismissRequest = { confirmCancel = false },
        title = { Text("Annullare la stampa?") },
        text = { Text("Il riscaldamento si spegne e l'ugello si alza.") },
        confirmButton = { Button(onClick = { confirmCancel = false; vm.cancel() }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("Annulla stampa") } },
        dismissButton = { TextButton(onClick = { confirmCancel = false }) { Text("Continua") } },
    )
}

/** Forma "cookie" che gira mentre stampa (Material 3 Expressive). */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StatusBlob(ui: UiState) {
    val s = ui.status
    val spin = rememberInfiniteTransition(label = "spin")
    val angle by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(8000, easing = LinearEasing), RepeatMode.Restart), label = "a")
    val shape = when {
        s.printing -> MaterialShapes.Cookie9Sided
        s.paused -> MaterialShapes.Pill
        ui.reachable && s.state == "idle" -> MaterialShapes.Cookie4Sided
        else -> MaterialShapes.Circle
    }
    val color by animateColorAsState(
        when {
            s.active -> MaterialTheme.colorScheme.primary
            ui.reachable && s.state == "idle" -> MaterialTheme.colorScheme.secondary
            else -> MaterialTheme.colorScheme.error
        }, label = "b"
    )
    Box(
        Modifier.size(56.dp).rotate(if (s.printing) angle else 0f).clip(shape.toShape()).background(color),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            when { s.paused -> Icons.Rounded.Pause; s.printing -> Icons.Rounded.PlayArrow; else -> Icons.Rounded.Home },
            null, tint = MaterialTheme.colorScheme.surface, modifier = Modifier.rotate(if (s.printing) -angle else 0f),
        )
    }
}

@Composable
private fun TempCard(s: PrinterStatus, vm: MainViewModel) {
    Card(shape = MaterialTheme.shapes.extraLarge, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row {
                Temp("Ugello", s.tn, s.tnt, Modifier.weight(1f))
                Temp("Piatto", s.tb, s.tbt, Modifier.weight(1f))
            }
            if (!s.active) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { vm.preheat(200, 60) }, Modifier.weight(1f), contentPadding = PaddingValues(8.dp)) { Text("PLA") }
                FilledTonalButton(onClick = { vm.preheat(230, 70) }, Modifier.weight(1f), contentPadding = PaddingValues(8.dp)) { Text("PETG") }
                OutlinedButton(onClick = { vm.preheat(0, 0) }, Modifier.weight(1f), contentPadding = PaddingValues(8.dp)) { Text("Spegni") }
            }
        }
    }
}

@Composable
private fun Temp(label: String, cur: Float, target: Float, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.Bottom) {
            Text("${cur.toInt()}°", fontSize = 36.sp, fontWeight = FontWeight.SemiBold)
            if (target > 0) Text("  → ${target.toInt()}°", style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(bottom = 6.dp))
        }
    }
}

@Composable
private fun FileRow(f: GcodeFile, s: PrinterStatus, vm: MainViewModel) {
    var confirm by remember { mutableStateOf<String?>(null) }
    Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            headlineContent = { Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            supportingContent = { Text(mb(f.size) + " compresso") },
            trailingContent = {
                Row {
                    IconButton(onClick = { confirm = "print" }, enabled = s.state == "idle") { Icon(Icons.Rounded.PlayArrow, "Stampa", tint = MaterialTheme.colorScheme.primary) }
                    IconButton(onClick = { confirm = "delete" }, enabled = !(s.active && s.file == f.name)) { Icon(Icons.Rounded.Delete, "Elimina") }
                }
            },
        )
    }
    confirm?.let { what ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (what == "print") "Stampare?" else "Eliminare?") },
            text = { Text(f.name) },
            confirmButton = {
                Button(onClick = { confirm = null; if (what == "print") vm.print(f.name) else vm.delete(f.name) }) {
                    Text(if (what == "print") "Stampa" else "Elimina")
                }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Annulla") } },
        )
    }
}

@Composable
private fun ControlsCard(ui: UiState, vm: MainViewModel) {
    var cmd by rememberSaveable { mutableStateOf("") }
    var showLog by rememberSaveable { mutableStateOf(false) }
    var confirmStop by remember { mutableStateOf(false) }
    val idle = ui.status.state == "idle"
    Card(shape = MaterialTheme.shapes.extraLarge, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Comandi", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { vm.command("G28") }, enabled = idle, modifier = Modifier.weight(1f), contentPadding = PaddingValues(6.dp)) { Text("Home") }
                FilledTonalButton(onClick = { vm.command("M84") }, enabled = idle, modifier = Modifier.weight(1f), contentPadding = PaddingValues(6.dp)) { Text("Motori off") }
                FilledTonalButton(onClick = { vm.command("M106 S255") }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(6.dp)) { Text("Ventola") }
                FilledTonalButton(onClick = { vm.command("M107") }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(6.dp)) { Text("Ventola off") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    cmd, { cmd = it }, modifier = Modifier.weight(1f), singleLine = true,
                    label = { Text("G-code (es. M503)") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (cmd.isNotBlank()) { vm.command(cmd); cmd = "" } }),
                )
                IconButton(onClick = { if (cmd.isNotBlank()) { vm.command(cmd); cmd = "" } }) { Icon(Icons.Rounded.Send, "Invia") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { showLog = !showLog }, modifier = Modifier.weight(1f)) { Text(if (showLog) "Nascondi console" else "Mostra console") }
                Button(onClick = { confirmStop = true }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("STOP") }
            }
            AnimatedVisibility(showLog) {
                Text(
                    ui.log.takeLast(60).joinToString("\n").ifEmpty { "(vuota)" },
                    fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp,
                    modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest).padding(10.dp),
                )
            }
        }
    }
    if (confirmStop) AlertDialog(
        onDismissRequest = { confirmStop = false },
        title = { Text("Arresto di emergenza?") },
        text = { Text("Ferma subito tutto (M112). Poi dovrai spegnere e riaccendere la stampante.") },
        confirmButton = { Button(onClick = { confirmStop = false; vm.emergency() }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("STOP") } },
        dismissButton = { TextButton(onClick = { confirmStop = false }) { Text("Annulla") } },
    )
}

// =====================================================================================
// Impostazioni e aggiornamenti
// =====================================================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSheet(ui: UiState, vm: MainViewModel, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    fun open(url: String) = ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    val up = ui.update
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Impostazioni", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Stampante: ${ui.host}\nFirmware XIAO: ${ui.status.fw.ifEmpty { "–" }} · App: ${BuildConfig.VERSION_NAME}" +
                    (if (ui.status.usb.isNotEmpty()) "\nUSB: ${ui.status.usb}" else "") +
                    (if (ui.reachable) "\nWi-Fi: ${ui.status.rssi} dBm" else ""),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider()
            if (up?.firmwareNewer == true) {
                Button(onClick = { onDismiss(); vm.updateFirmware() }, Modifier.fillMaxWidth().height(52.dp), enabled = !ui.status.active) {
                    Icon(Icons.Rounded.SystemUpdate, null); Spacer(Modifier.width(8.dp)); Text("Aggiorna firmware a ${up.release.version}")
                }
            }
            if (up?.appNewer == true) {
                Button(onClick = { up.release.apk?.let { open(it.url) } }, Modifier.fillMaxWidth().height(52.dp)) {
                    Icon(Icons.Rounded.SystemUpdate, null); Spacer(Modifier.width(8.dp)); Text("Scarica l'app ${up.release.version}")
                }
            }
            FilledTonalButton(onClick = { vm.checkUpdates() }, Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Refresh, null); Spacer(Modifier.width(8.dp)); Text("Controlla aggiornamenti")
            }
            FilledTonalButton(onClick = { ui.host?.let { open(it) } }, Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Language, null); Spacer(Modifier.width(8.dp)); Text("Apri la pagina web della stampante")
            }
            FilledTonalButton(onClick = { ui.host?.let { open("$it/wifi") } }, Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Wifi, null); Spacer(Modifier.width(8.dp)); Text("Cambia Wi-Fi della XIAO")
            }
            OutlinedButton(onClick = { onDismiss(); vm.setHost(null); vm.search() }, Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Search, null); Spacer(Modifier.width(8.dp)); Text("Cerca di nuovo / cambia stampante")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TaskDialog(t: Task, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = { if (t.done) onClose() },
        title = { Text(t.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                when {
                    t.error != null -> Text(t.error, color = MaterialTheme.colorScheme.error)
                    t.done -> Text(t.step)
                    else -> {
                        if (t.progress != null) {
                            val p by animateFloatAsState(t.progress, label = "t")
                            LinearWavyProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().height(14.dp))
                        } else LoadingIndicator(Modifier.size(64.dp))
                        Text(t.step, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = { if (t.done) TextButton(onClick = onClose) { Text("OK") } },
    )
}

private fun mb(b: Long): String = if (b >= 1_048_576) "%.1f MB".format(b / 1_048_576f) else "${b / 1024} KB"
