package com.peppedess.neptunelink.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.peppedess.neptunelink.MainViewModel
import com.peppedess.neptunelink.UiState

@Composable
fun App(vm: MainViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(ui.toast) {
        ui.toast?.let { snack.showSnackbar(it); vm.toastShown() }
    }

    if (ui.host == null) SetupScreen(ui, vm, snack) else MainShell(ui, vm, snack)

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

private data class Tab(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

private val tabs = listOf(
    Tab("Stampante", Icons.Rounded.Print),
    Tab("Controlli", Icons.Rounded.Tune),
    Tab("File", Icons.Rounded.Folder),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainShell(ui: UiState, vm: MainViewModel, snack: SnackbarHostState) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var settings by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? -> uri?.let { vm.upload(it) } }
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(statusColor(ui)))
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("Neptune 3 Pro", fontWeight = FontWeight.SemiBold)
                            Text(subtitle(ui), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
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
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i, onClick = { tab = i },
                        icon = { Icon(t.icon, null) }, label = { Text(t.label) },
                    )
                }
            }
        },
        floatingActionButton = {
            if (tab == 2) ExtendedFloatingActionButton(
                onClick = { picker.launch(arrayOf("*/*")) },
                icon = { Icon(Icons.Rounded.Add, null) },
                text = { Text("Carica G-code") },
            )
        },
    ) { pad ->
        AnimatedContent(targetState = tab, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "tab") { t ->
            when (t) {
                0 -> PrinterTab(ui, vm, pad)
                1 -> ControlsTab(ui, vm, pad)
                else -> FilesTab(ui, vm, pad)
            }
        }
    }

    if (settings) SettingsSheet(ui, vm) { settings = false }
}

private fun subtitle(ui: UiState): String = when {
    !ui.reachable -> "XIAO non raggiungibile"
    ui.status.state == "offline" -> "Stampante non collegata"
    ui.status.printing -> "In stampa · ${ui.status.progress.toInt()}%"
    ui.status.paused -> "In pausa · ${ui.status.progress.toInt()}%"
    else -> "Pronta · ${ui.status.tn.toInt()}° / ${ui.status.tb.toInt()}°"
}

@Composable
private fun statusColor(ui: UiState): Color = when {
    !ui.reachable || ui.status.state == "offline" -> MaterialTheme.colorScheme.error
    ui.status.paused -> MaterialTheme.colorScheme.tertiary
    ui.status.active -> MaterialTheme.colorScheme.primary
    else -> Color(0xFF3ECF8E)
}
