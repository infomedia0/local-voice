package com.localvoice.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.localvoice.ml.Transcriber
import com.localvoice.status.*

val RecRed = Color(0xFFE53935)

/** Always-visible bottom bar: what the app is doing, which models, and system usage. */
@Composable
fun StatusBar(s: StatusState, now: Long) {
    Surface(tonalElevation = 3.dp, shadowElevation = 8.dp) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            s.rec?.let { r ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (r.stage == RecStage.RECORDING) PulsingDot()
                    Text(
                        "${stageLabel(r.stage)} · ${r.name} · ${Transcriber.mmss((r.endMs ?: now) - r.startMs)}",
                        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    if (r.stage == RecStage.RECORDING) LevelMeter(r.level, Modifier.width(48.dp))
                }
            }
            if (s.activities.isEmpty() && s.rec == null)
                Text("Idle", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            s.activities.values.forEach { a -> ActivityLine(a) }
            val w = s.whisperModel + if (s.whisperLoaded > 0) " ●" else ""
            val g = s.gemmaModel + if (s.gemmaBackend.isNotEmpty()) " ● ${s.gemmaBackend}" else ""
            Text("Whisper: $w   Gemma: $g", style = MaterialTheme.typography.labelSmall, maxLines = 1,
                overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SysLine(s.sys)
        }
    }
}

private fun stageLabel(st: RecStage) = when (st) {
    RecStage.RECORDING -> "REC"; RecStage.FINALIZING -> "Finishing"; RecStage.SUMMARIZING -> "Summarizing"
    RecStage.DONE -> "Saved"; RecStage.FAILED -> "Failed"
}

@Composable
private fun ActivityLine(a: Activity) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(a.title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            if (a.model.isNotEmpty()) Text("  ${a.model}", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(a.detail, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (a.busy) {
            val m = Modifier.fillMaxWidth().height(3.dp)
            if (a.progress == null) LinearProgressIndicator(m) else LinearProgressIndicator(progress = { a.progress }, modifier = m)
        }
    }
}

@Composable
private fun SysLine(y: Sys) {
    val thermalColor = when (y.thermal) {
        "Normal", "Light", "" -> MaterialTheme.colorScheme.onSurfaceVariant
        "Moderate" -> Color(0xFFF9A825)
        else -> RecRed
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val st = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace)
        Text("CPU ${y.cpuPct.toInt()}%", style = st)
        Text("App ${"%.1f".format(y.appMemMb / 1024f)}G", style = st)
        Text("Free ${"%.1f".format(y.availMemMb / 1024f)}/${"%.0f".format(y.totalMemMb / 1024f)}G", style = st)
        Text("${"%.1f".format(y.batteryTempC)}°C ${y.thermal}", style = st, color = thermalColor)
        Text("${y.batteryPct}%${if (y.charging) "⚡" else ""}", style = st)
    }
}

@Composable
fun PulsingDot(size: Int = 10) {
    val a by rememberInfiniteTransition(label = "rec").animateFloat(
        0.25f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "a")
    Box(Modifier.size(size.dp).alpha(a).clip(CircleShape).background(RecRed))
}

@Composable
fun LevelMeter(level: Float, modifier: Modifier = Modifier) {
    Box(modifier.height(6.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(level.coerceIn(0f, 1f)).background(if (level > 0.85f) RecRed else Color(0xFF43A047)))
    }
}
