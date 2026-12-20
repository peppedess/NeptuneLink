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

// =====================================================================================
// Primo avvio: trova la stampante o configura una XIAO nuova
// =====================================================================================
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SetupScreen(ui: UiState, vm: MainViewModel, snack: SnackbarHostState) {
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
// Impostazioni e aggiornamenti
// =====================================================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsSheet(ui: UiState, vm: MainViewModel, onDismiss: () -> Unit) {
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
internal fun TaskDialog(t: Task, onClose: () -> Unit) {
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

internal fun mb(b: Long): String = if (b >= 1_048_576) "%.1f MB".format(b / 1_048_576f) else "${b / 1024} KB"
