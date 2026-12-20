package com.peppedess.neptunelink.ui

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.peppedess.neptunelink.GcodeFile
import com.peppedess.neptunelink.MainViewModel
import com.peppedess.neptunelink.UiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun FilesTab(ui: UiState, vm: MainViewModel, pad: PaddingValues) {
    val files = ui.files
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 8.dp, bottom = pad.calculateBottomPadding() + 96.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Section(title = "Memoria della XIAO") {
                val used = if (files.total > 0) files.used.toFloat() / files.total else 0f
                LinearProgressIndicator(progress = { used }, modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)))
                Text(
                    "${mb(files.used)} usati su ${mb(files.total)} · i file sono salvati compressi (circa 5 volte più piccoli)",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (files.files.isEmpty()) item {
            Column(Modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.Description, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.outline)
                Spacer(Modifier.height(12.dp))
                Text("Nessun file sulla stampante", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Tocca \"Carica G-code\" oppure, da qualsiasi app, Condividi → NeptuneLink.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(files.files.sortedByDescending { it.t }, key = { it.name }) { f -> FileCard(f, ui, vm) }
    }
}

@Composable
private fun FileCard(f: GcodeFile, ui: UiState, vm: MainViewModel) {
    var confirm by remember { mutableStateOf<String?>(null) }
    val s = ui.status
    val printingThis = s.active && s.file == f.name
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (printingThis) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer
        ),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Description, null, tint = MaterialTheme.colorScheme.onSecondaryContainer) }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(f.name.removeSuffix(".gcode"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    buildString {
                        append(mb(f.size))
                        if (f.t > 1_600_000_000L) append(" · " + SimpleDateFormat("d MMM HH:mm", Locale.ITALIAN).format(Date(f.t * 1000)))
                        if (printingThis) append(" · in stampa")
                    },
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = { confirm = "delete" }, enabled = !printingThis) { Icon(Icons.Rounded.Delete, "Elimina") }
            FilledIconButton(onClick = { confirm = "print" }, enabled = s.idle) { Icon(Icons.Rounded.PlayArrow, "Stampa") }
        }
    }
    confirm?.let { what ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (what == "print") "Avviare la stampa?" else "Eliminare il file?") },
            text = { Text(f.name) },
            confirmButton = {
                Button(
                    onClick = { confirm = null; if (what == "print") vm.print(f.name) else vm.delete(f.name) },
                    colors = if (what == "delete") ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error) else ButtonDefaults.buttonColors(),
                ) { Text(if (what == "print") "Stampa" else "Elimina") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Annulla") } },
        )
    }
}
