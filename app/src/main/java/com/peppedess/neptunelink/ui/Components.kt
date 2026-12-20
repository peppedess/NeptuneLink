package com.peppedess.neptunelink.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.peppedess.neptunelink.TempHistory

/** Scheda arrotondata nello stile delle app delle stampanti (Bambu Handy). */
@Composable
fun Section(
    modifier: Modifier = Modifier,
    title: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (title != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                trailing?.invoke()
            }
            content()
        }
    }
}

/** Riquadro grande toccabile: icona, valore, etichetta (temperature, ventola, luce). */
@Composable
fun StatTile(
    icon: ImageVector,
    label: String,
    value: String,
    sub: String?,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val bg = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    val fg = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    Column(
        modifier
            .clip(RoundedCornerShape(22.dp))
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(32.dp).clip(CircleShape).background(fg.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, Modifier.size(18.dp), tint = fg) }
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, color = fg.copy(alpha = 0.8f))
        }
        Text(value, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, color = fg)
        Text(sub ?: " ", style = MaterialTheme.typography.labelMedium, color = fg.copy(alpha = 0.7f))
    }
}

/** Disegno stilizzato della Neptune 3 Pro: l'oggetto "cresce" con l'avanzamento. */
@Composable
fun PrinterIllustration(progress: Float, printing: Boolean, modifier: Modifier = Modifier) {
    val p by animateFloatAsState(progress.coerceIn(0f, 1f), label = "p")
    val frame = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
    val bed = MaterialTheme.colorScheme.outline
    val obj = MaterialTheme.colorScheme.primary
    val hot = MaterialTheme.colorScheme.tertiary
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val left = w * 0.18f; val right = w * 0.82f
        val top = h * 0.08f; val baseY = h * 0.86f
        val sw = w * 0.035f
        // base
        drawRoundRect(frame, Offset(w * 0.08f, baseY), Size(w * 0.84f, h * 0.1f), CornerRadius(12f, 12f))
        // montanti e traversa
        drawRoundRect(frame, Offset(left - sw / 2, top), Size(sw, baseY - top), CornerRadius(6f, 6f))
        drawRoundRect(frame, Offset(right - sw / 2, top), Size(sw, baseY - top), CornerRadius(6f, 6f))
        drawRoundRect(frame, Offset(left - sw, top - sw / 2), Size(right - left + 2 * sw, sw), CornerRadius(6f, 6f))
        // piatto
        val bedY = baseY - h * 0.07f
        drawRoundRect(bed, Offset(w * 0.22f, bedY), Size(w * 0.56f, h * 0.035f), CornerRadius(6f, 6f))
        // oggetto stampato
        val maxObjH = h * 0.34f
        val objH = maxObjH * (if (printing) p else 0f)
        if (objH > 1f) {
            drawRoundRect(obj, Offset(w * 0.40f, bedY - objH), Size(w * 0.2f, objH), CornerRadius(8f, 8f))
        }
        // asse X (gantry) e testina, appena sopra l'oggetto
        val gantryY = bedY - objH - h * 0.13f
        drawRoundRect(frame, Offset(left, gantryY), Size(right - left, h * 0.03f), CornerRadius(4f, 4f))
        val headX = w * 0.5f
        drawRoundRect(frame, Offset(headX - w * 0.07f, gantryY - h * 0.05f), Size(w * 0.14f, h * 0.11f), CornerRadius(8f, 8f))
        val nozzle = Path().apply {
            moveTo(headX - w * 0.02f, gantryY + h * 0.06f); lineTo(headX + w * 0.02f, gantryY + h * 0.06f); lineTo(headX, gantryY + h * 0.09f); close()
        }
        drawPath(nozzle, if (printing) hot else frame)
    }
}

/** Grafico delle temperature (ultimi minuti): ugello e piatto, linee tratteggiate = obiettivo. */
@Composable
fun TempChart(t: TempHistory, modifier: Modifier = Modifier) {
    val nozzle = MaterialTheme.colorScheme.primary
    val bedC = MaterialTheme.colorScheme.tertiary
    val grid = MaterialTheme.colorScheme.outlineVariant
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(140.dp)) {
            val all = t.n + t.b + t.nt + t.bt
            val maxV = ((all.maxOrNull() ?: 50f).coerceAtLeast(50f) / 50f).let { kotlin.math.ceil(it) * 50f }
            val w = size.width; val h = size.height
            for (k in 0..4) {
                val y = h - h * k / 4f
                drawLine(grid, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
            }
            fun series(v: List<Float>, c: Color, dashed: Boolean) {
                if (v.size < 2) return
                val path = Path()
                v.forEachIndexed { i, value ->
                    val x = w * i / (v.size - 1)
                    val y = h - h * (value / maxV).coerceIn(0f, 1f)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(
                    path, c,
                    style = Stroke(
                        width = if (dashed) 2.5f else 5f,
                        pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(12f, 10f)) else null,
                    ),
                )
            }
            series(t.nt, nozzle.copy(alpha = 0.5f), true)
            series(t.bt, bedC.copy(alpha = 0.5f), true)
            series(t.n, nozzle, false)
            series(t.b, bedC, false)
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Legend(nozzle, "Ugello"); Legend(bedC, "Piatto")
            Text("ultimi ${t.n.size * t.interval / 60} min", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Legend(c: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(c))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

/** Foglio con slider per impostare un valore (temperatura, ventola, velocità…). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ValueSheet(
    title: String,
    unit: String,
    current: Float,
    initial: Int,
    max: Int,
    step: Int,
    presets: List<Pair<String, Int>>,
    offLabel: String? = "Spegni",
    onDismiss: () -> Unit,
    onSet: (Int) -> Unit,
) {
    var v by remember { mutableFloatStateOf(initial.toFloat()) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text("Attuale: ${current.toInt()}$unit", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("${v.toInt()}$unit", fontSize = 48.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.CenterHorizontally))
            Slider(
                value = v, onValueChange = { v = (Math.round(it / step) * step).toFloat() },
                valueRange = 0f..max.toFloat(),
            )
            if (presets.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                presets.forEach { (label, value) ->
                    FilterChip(selected = v.toInt() == value, onClick = { v = value.toFloat() }, label = { Text(label) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (offLabel != null) OutlinedButton(onClick = { onSet(0); onDismiss() }, modifier = Modifier.weight(1f).height(52.dp)) { Text(offLabel) }
                Button(onClick = { onSet(v.toInt()); onDismiss() }, modifier = Modifier.weight(1f).height(52.dp)) { Text("Imposta") }
            }
        }
    }
}

fun fmtDuration(s: Long): String {
    if (s < 0) return "–"
    val h = s / 3600; val m = (s % 3600) / 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}
