package com.peppedess.neptunelink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Grid4x4
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.peppedess.neptunelink.MainViewModel
import com.peppedess.neptunelink.UiState

private data class Confirm(val title: String, val text: String, val action: () -> Unit)

@Composable
fun ControlsTab(ui: UiState, vm: MainViewModel, pad: PaddingValues) {
    val s = ui.status
    val canMove = s.online && !s.active
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 8.dp, bottom = pad.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { MoveCard(ui, vm, canMove) }
        item { ExtruderCard(ui, vm, canMove) }
        item {
            Section(title = "Manutenzione") {
                Column {
                    MaintRow(Icons.Rounded.Home, "Home di tutti gli assi", "G28", canMove) { vm.home() }
                    MaintRow(Icons.Rounded.LockOpen, "Sblocca i motori", "Per muovere a mano testina e piatto", canMove) { vm.motorsOff() }
                    MaintRow(Icons.Rounded.Grid4x4, "Livellamento automatico del piatto", "Sonda 36 punti e salva la mappa (G29)", canMove) {
                        confirm = Confirm("Livellare il piatto?", "Pulisci l'ugello e il piatto. La stampante fa l'home, misura il piatto e salva la mappa. Dura qualche minuto.") { vm.levelBed() }
                    }
                    MaintRow(Icons.Rounded.Thermostat, "Calibra PID ugello (210°)", "Temperature più stabili. ~5 minuti", canMove) {
                        confirm = Confirm("Calibrare il PID dell'ugello?", "L'ugello si scalda a 210° e oscilla per qualche minuto. Non lasciare filamento sul piatto.") { vm.pidNozzle() }
                    }
                    MaintRow(Icons.Rounded.Thermostat, "Calibra PID piatto (60°)", "~10 minuti", canMove) {
                        confirm = Confirm("Calibrare il PID del piatto?", "Il piatto si scalda a 60° e oscilla per una decina di minuti.") { vm.pidBed() }
                    }
                    MaintRow(Icons.Rounded.Save, "Salva impostazioni", "Scrive le impostazioni correnti nella EEPROM (M500)", s.online) { vm.saveSettings() }
                    MaintRow(Icons.Rounded.Info, "Informazioni firmware", ui.status.fwName.ifEmpty { "Mostra versione e impostazioni nella console" }, s.online) { vm.firmwareInfo() }
                }
            }
        }
        item { ConsoleCard(ui, vm) }
    }
    confirm?.let { c ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(c.title) },
            text = { Text(c.text) },
            confirmButton = { Button(onClick = { confirm = null; c.action() }) { Text("Avvia") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Annulla") } },
        )
    }
}

/** Joystick X/Y circolare + colonna Z, come nelle app Bambu. */
@Composable
private fun MoveCard(ui: UiState, vm: MainViewModel, enabled: Boolean) {
    val steps = listOf(0.1f, 1f, 10f, 50f)
    var step by rememberSaveable { mutableFloatStateOf(10f) }
    val s = ui.status
    Section(
        title = "Movimento",
        trailing = { Text("X ${fmt(s.x)} · Y ${fmt(s.y)} · Z ${fmt(s.z)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            steps.forEach { v ->
                FilterChip(selected = step == v, onClick = { step = v }, label = { Text("${fmt(v)} mm") })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly, modifier = Modifier.fillMaxWidth()) {
            // Joystick XY
            Box(
                Modifier.size(200.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                JogButton(Icons.Rounded.KeyboardArrowUp, "Y+", enabled, Modifier.align(Alignment.TopCenter).padding(top = 6.dp)) { vm.jog('Y', step) }
                JogButton(Icons.Rounded.KeyboardArrowDown, "Y−", enabled, Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp)) { vm.jog('Y', -step) }
                JogButton(Icons.Rounded.KeyboardArrowLeft, "X−", enabled, Modifier.align(Alignment.CenterStart).padding(start = 6.dp)) { vm.jog('X', -step) }
                JogButton(Icons.Rounded.KeyboardArrowRight, "X+", enabled, Modifier.align(Alignment.CenterEnd).padding(end = 6.dp)) { vm.jog('X', step) }
                FilledTonalIconButton(
                    onClick = { vm.home("X Y") }, enabled = enabled, modifier = Modifier.size(64.dp),
                ) { Icon(Icons.Rounded.Home, "Home X Y") }
            }
            // Colonna Z
            Column(
                Modifier.clip(RoundedCornerShape(40.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                JogButton(Icons.Rounded.KeyboardArrowUp, "Z+", enabled, Modifier) { vm.jog('Z', step.coerceAtMost(10f)) }
                Text("Z", fontWeight = FontWeight.Bold)
                IconButton(onClick = { vm.home("Z") }, enabled = enabled) { Icon(Icons.Rounded.Home, "Home Z") }
                JogButton(Icons.Rounded.KeyboardArrowDown, "Z−", enabled, Modifier) { vm.jog('Z', -step.coerceAtMost(10f)) }
            }
        }
        if (!enabled) Text(
            if (s.active) "Il movimento manuale è bloccato durante la stampa." else "Collega la stampante per muovere gli assi.",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun JogButton(icon: ImageVector, desc: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    IconButton(
        onClick = onClick, enabled = enabled, modifier = modifier.size(52.dp),
        colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.primary),
    ) { Icon(icon, desc, Modifier.size(36.dp)) }
}

@Composable
private fun ExtruderCard(ui: UiState, vm: MainViewModel, enabled: Boolean) {
    var amount by rememberSaveable { mutableIntStateOf(10) }
    val hot = ui.status.tn >= 170
    Section(
        title = "Estrusore e filamento",
        trailing = { Text("${ui.status.tn.toInt()}°", style = MaterialTheme.typography.labelLarge, color = if (hot) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(5, 10, 50).forEach { v -> FilterChip(selected = amount == v, onClick = { amount = v }, label = { Text("$v mm") }) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTonalButton(onClick = { vm.extrude(amount) }, enabled = enabled, modifier = Modifier.weight(1f)) { Text("Estrudi") }
            FilledTonalButton(onClick = { vm.extrude(-amount) }, enabled = enabled, modifier = Modifier.weight(1f)) { Text("Ritrai") }
        }
        if (!hot) Text("Per estrudere l'ugello deve essere almeno a 170°.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider()
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { vm.filament(load = true) }, enabled = enabled, modifier = Modifier.weight(1f).height(52.dp)) {
                Icon(Icons.Rounded.Download, null); Spacer(Modifier.width(6.dp)); Text("Carica")
            }
            Button(onClick = { vm.filament(load = false) }, enabled = enabled, modifier = Modifier.weight(1f).height(52.dp)) {
                Icon(Icons.Rounded.Upload, null); Spacer(Modifier.width(6.dp)); Text("Scarica")
            }
        }
        Text("Carica/Scarica scaldano l'ugello a 210° (PLA) e fanno tutto da sole.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MaintRow(icon: ImageVector, title: String, sub: String, enabled: Boolean, onClick: () -> Unit) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(icon, null, tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline) },
        headlineContent = { Text(title, color = if (enabled) Color.Unspecified else MaterialTheme.colorScheme.outline) },
        supportingContent = { Text(sub) },
        modifier = Modifier.clip(RoundedCornerShape(16.dp)).then(
            if (enabled) Modifier.clickable(onClick = onClick) else Modifier
        ),
    )
}

@Composable
private fun ConsoleCard(ui: UiState, vm: MainViewModel) {
    var cmd by rememberSaveable { mutableStateOf("") }
    var confirmStop by remember { mutableStateOf(false) }
    Section(title = "Console", trailing = {
        Button(
            onClick = { confirmStop = true },
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
        ) { Text("STOP") }
    }) {
        Text(
            ui.log.takeLast(40).joinToString("\n").ifEmpty { "(vuota)" },
            fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLowest).padding(12.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                cmd, { cmd = it }, modifier = Modifier.weight(1f), singleLine = true,
                label = { Text("G-code (es. M503)") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (cmd.isNotBlank()) { vm.command(cmd); cmd = "" } }),
            )
            IconButton(onClick = { if (cmd.isNotBlank()) { vm.command(cmd); cmd = "" } }) { Icon(Icons.AutoMirrored.Rounded.Send, "Invia") }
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
