package com.peppedess.neptunelink.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.SquareFoot
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.peppedess.neptunelink.MainViewModel
import com.peppedess.neptunelink.UiState
import java.util.Locale

private enum class Sheet { NONE, NOZZLE, BED, FAN }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PrinterTab(ui: UiState, vm: MainViewModel, pad: PaddingValues) {
    val s = ui.status
    var sheet by remember { mutableStateOf(Sheet.NONE) }
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 8.dp, bottom = pad.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { DeviceCard(ui, vm) }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatTile(
                        Icons.Rounded.LocalFireDepartment, "Ugello", "${s.tn.toInt()}°",
                        if (s.tnt > 0) "→ ${s.tnt.toInt()}°" else "spento",
                        Modifier.weight(1f), active = s.tnt > 0, enabled = s.online,
                    ) { sheet = Sheet.NOZZLE }
                    StatTile(
                        Icons.Rounded.SquareFoot, "Piatto", "${s.tb.toInt()}°",
                        if (s.tbt > 0) "→ ${s.tbt.toInt()}°" else "spento",
                        Modifier.weight(1f), active = s.tbt > 0, enabled = s.online,
                    ) { sheet = Sheet.BED }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatTile(
                        Icons.Rounded.Air, "Ventola", "${s.fan}%", if (s.fan > 0) "accesa" else "spenta",
                        Modifier.weight(1f), active = s.fan > 0, enabled = s.online,
                    ) { sheet = Sheet.FAN }
                    StatTile(
                        Icons.Rounded.Lightbulb, "Luce",
                        when (s.light) { 1 -> "Accesa"; 0 -> "Spenta"; else -> "Prova" },
                        if (s.light < 0) "non segnalata dal firmware" else "tocca per cambiare",
                        Modifier.weight(1f), active = s.light == 1, enabled = s.online,
                    ) { vm.setLight(s.light != 1) }
                }
            }
        }
        item { SpeedCard(ui, vm) }
        if (s.active) item { TuneCard(ui, vm) }
        item { Section(title = "Temperature") { TempChart(ui.temps) } }
    }
    when (sheet) {
        Sheet.NOZZLE -> ValueSheet(
            "Temperatura ugello", "°", s.tn, if (s.tnt > 0) s.tnt.toInt() else 200, 260, 5,
            listOf("PLA" to 205, "PETG" to 235, "TPU" to 225, "ABS" to 245),
            onDismiss = { sheet = Sheet.NONE },
        ) { vm.setNozzle(it) }
        Sheet.BED -> ValueSheet(
            "Temperatura piatto", "°", s.tb, if (s.tbt > 0) s.tbt.toInt() else 60, 110, 5,
            listOf("PLA" to 60, "PETG" to 75, "TPU" to 50, "ABS" to 100),
            onDismiss = { sheet = Sheet.NONE },
        ) { vm.setBed(it) }
        Sheet.FAN -> ValueSheet(
            "Ventola pezzo", "%", s.fan.toFloat(), if (s.fan > 0) s.fan else 100, 100, 5,
            listOf("50%" to 50, "75%" to 75, "100%" to 100),
            onDismiss = { sheet = Sheet.NONE },
        ) { vm.setFan(it) }
        Sheet.NONE -> {}
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DeviceCard(ui: UiState, vm: MainViewModel) {
    val s = ui.status
    var confirmStop by remember { mutableStateOf(false) }
    val gradient = Brush.verticalGradient(
        listOf(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.surfaceContainerHigh)
    )
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(gradient).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PrinterIllustration(s.progress / 100f, s.active, Modifier.size(width = 120.dp, height = 130.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(stateText(ui), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                if (s.active) {
                    Text("${s.progress.toInt()}%", fontSize = 44.sp, fontWeight = FontWeight.Bold)
                    Text(s.file, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                } else {
                    Text(
                        if (s.online) "Pronta a stampare" else if (ui.reachable) "Collega la stampante alla XIAO" else "XIAO non raggiungibile",
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        if (s.online) "X ${fmt(s.x)}  Y ${fmt(s.y)}  Z ${fmt(s.z)}" else "Controlla alimentazione e Wi-Fi",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        AnimatedVisibility(s.active) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                val p by animateFloatAsState(s.progress / 100f, label = "p")
                LinearWavyProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().height(14.dp))
                Row {
                    Info("Rimanente", if (s.remaining >= 0) fmtDuration(s.remaining) else "stima…", Modifier.weight(1f))
                    Info("Trascorso", fmtDuration(s.elapsed), Modifier.weight(1f))
                    Info("Strato", if (s.layer > 0) "${s.layer}" else "–", Modifier.weight(1f))
                    Info("Altezza", "${fmt(s.z)} mm", Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (s.paused) Button(onClick = { vm.resume() }, Modifier.weight(1f).height(52.dp)) {
                        Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Riprendi")
                    } else Button(onClick = { vm.pause() }, Modifier.weight(1f).height(52.dp)) {
                        Icon(Icons.Rounded.Pause, null); Spacer(Modifier.width(6.dp)); Text("Pausa")
                    }
                    OutlinedButton(
                        onClick = { confirmStop = true }, modifier = Modifier.weight(1f).height(52.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Icon(Icons.Rounded.Close, null); Spacer(Modifier.width(6.dp)); Text("Annulla") }
                }
            }
        }
    }
    if (confirmStop) AlertDialog(
        onDismissRequest = { confirmStop = false },
        title = { Text("Annullare la stampa?") },
        text = { Text("Il riscaldamento si spegne e l'ugello si alza.") },
        confirmButton = { Button(onClick = { confirmStop = false; vm.cancel() }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("Annulla stampa") } },
        dismissButton = { TextButton(onClick = { confirmStop = false }) { Text("Continua") } },
    )
}

@Composable
private fun Info(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Livelli di velocità come nelle app Bambu: modificano il moltiplicatore M220. */
@Composable
private fun SpeedCard(ui: UiState, vm: MainViewModel) {
    val levels = listOf("Silenziosa" to 50, "Standard" to 100, "Sport" to 125, "Turbo" to 150)
    val feed = ui.status.feed
    Section(title = "Velocità di stampa", trailing = { Text("$feed%", style = MaterialTheme.typography.labelLarge) }) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            levels.forEachIndexed { i, (label, v) ->
                SegmentedButton(
                    selected = feed == v,
                    onClick = { vm.setFeed(v) },
                    shape = SegmentedButtonDefaults.itemShape(i, levels.size),
                    enabled = ui.status.online,
                    label = { Text(label, maxLines = 1, fontSize = 12.sp) },
                    icon = {},
                )
            }
        }
    }
}

/** Regolazioni durante la stampa: flusso e Z-offset al volo. */
@Composable
private fun TuneCard(ui: UiState, vm: MainViewModel) {
    var zOffset by rememberSaveable { mutableFloatStateOf(0f) }
    Section(title = "Regolazioni al volo") {
        Stepper("Flusso", "${ui.status.flow}%", onMinus = { vm.setFlow(ui.status.flow - 2) }, onPlus = { vm.setFlow(ui.status.flow + 2) })
        Stepper(
            "Z-offset (babystep)", "${if (zOffset > 0) "+" else ""}${fmt(zOffset)} mm",
            onMinus = { zOffset -= 0.05f; vm.babystep(-0.05f) },
            onPlus = { zOffset += 0.05f; vm.babystep(0.05f) },
        )
        Text(
            "Primo strato troppo schiacciato → Z+. Non si attacca → Z−.",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun Stepper(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        FilledTonalIconButton(onClick = onMinus) { Icon(Icons.Rounded.Remove, "Diminuisci") }
        Spacer(Modifier.width(8.dp))
        FilledTonalIconButton(onClick = onPlus) { Icon(Icons.Rounded.Add, "Aumenta") }
    }
}

fun stateText(ui: UiState): String = when {
    !ui.reachable -> "NON RAGGIUNGIBILE"
    ui.status.state == "offline" -> "STAMPANTE NON COLLEGATA"
    ui.status.printing -> "IN STAMPA"
    ui.status.paused -> "IN PAUSA"
    else -> "PRONTA"
}

fun fmt(v: Float): String = String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.').ifEmpty { "0" }
