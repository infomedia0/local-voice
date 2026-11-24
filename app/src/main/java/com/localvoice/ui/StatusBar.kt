package com.localvoice.ui

import android.content.Context
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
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
import androidx.compose.ui.platform.LocalContext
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
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("ui", Context.MODE_PRIVATE) }
    var collapsed by remember { mutableStateOf(prefs.getBoolean("barCollapsed", false)) }
    fun toggle() { collapsed = !collapsed; prefs.edit().putBoolean("barCollapsed", collapsed).apply() }
    Surface(tonalElevation = 3.dp, shadowElevation = 8.dp) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 6.dp)
                .animateContentSize(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // Header row: always visible. Collapsed, it is the single summary line.
            Row(Modifier.fillMaxWidth().clickable { toggle() }, verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (s.rec?.stage == RecStage.RECORDING) PulsingDot()
                if (collapsed) {
                    val (line, warn) = summaryLine(s, now)
                    Text(line, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        color = if (warn) RecRed else MaterialTheme.colorScheme.onSurface)
                } else {
                    val n = s.activities.size
                    Text(when {
                        s.rec != null -> "${stageLabel(s.rec.stage)} · ${s.rec.name} · ${Transcriber.mmss((s.rec.endMs ?: now) - s.rec.startMs)}"
                        n == 0 -> "Idle · no tasks running"
                        else -> "Tasks running: $n"
                    }, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (s.rec?.stage == RecStage.RECORDING) LevelMeter(s.rec.level, Modifier.width(48.dp))
                }
                Icon(if (collapsed) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (collapsed) "Expand status" else "Collapse status",
                    modifier = Modifier.padding(8.dp).size(20.dp))
            }
            if (!collapsed) {
                if (s.rec != null && s.activities.isNotEmpty())
                    Text("Tasks running: ${s.activities.size}", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                s.activities.values.forEach { a -> ActivityLine(a, now) }
                val w = s.whisperModel + if (s.whisperLoaded > 0) " ●" else ""
                val g = s.gemmaModel + if (s.gemmaBackend.isNotEmpty()) " ● ${s.gemmaBackend}" else ""
                Text("Whisper: $w   Gemma: $g", style = MaterialTheme.typography.labelSmall, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SysLine(s.sys)
            }
        }
    }
}

/**
 * The collapsed line, most important first:
 * recording state + timer, then the busiest task's step and %, "+N" more tasks, then CPU and temperature.
 * Returns (text, warn) where warn = thermal Severe or worse.
 */
private fun summaryLine(s: StatusState, now: Long): Pair<String, Boolean> {
    val parts = mutableListOf<String>()
    s.rec?.let { parts += "${stageLabel(it.stage)} ${Transcriber.mmss((it.endMs ?: now) - it.startMs)}" }
    val tasks = s.activities.values.toList()
    val top = tasks.firstOrNull { it.busy } ?: tasks.firstOrNull()
    top?.let { a ->
        val step = a.step.ifEmpty { a.task }.substringBefore(" · ")
        val pct = (a.overall ?: a.progress)?.let { " ${(it * 100).toInt()}%" } ?: ""
        parts += "$step$pct"
    }
    if (tasks.size > 1) parts += "+${tasks.size - 1}"
    if (s.rec == null && tasks.isEmpty()) parts += "Idle"
    val y = s.sys
    parts += "CPU ${y.cpuPct.toInt()}%"
    parts += "${"%.0f".format(y.batteryTempC)}°C" + if (y.thermal !in setOf("", "Normal", "Light")) " ${y.thermal}" else ""
    return parts.joinToString(" · ") to (y.thermal in setOf("Severe", "Critical", "Emergency", "Shutdown"))
}

private fun stageLabel(st: RecStage) = when (st) {
    RecStage.RECORDING -> "REC"; RecStage.FINALIZING -> "Finishing"; RecStage.SUMMARIZING -> "Summarizing"
    RecStage.DONE -> "Saved"; RecStage.FAILED -> "Failed"
}

@Composable
private fun ActivityLine(a: Activity, now: Long) {
    // Step progress: real value, or an estimate from the expected duration (e.g. last chunk's time).
    val est = a.progress ?: if (a.busy && a.expectedMs > 0 && a.stepStartedMs > 0)
        ((now - a.stepStartedMs).toFloat() / a.expectedMs).coerceIn(0f, 0.95f) else null
    val stepElapsed = if (a.stepStartedMs > 0) now - a.stepStartedMs else 0L
    val eta = when {
        a.progress != null && a.progress in 0.03f..0.999f && stepElapsed > 1500 -> (stepElapsed * (1 - a.progress) / a.progress).toLong()
        a.progress == null && a.busy && a.expectedMs > 0 -> (a.expectedMs - stepElapsed).coerceAtLeast(0)
        else -> null
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
        .padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(a.task.ifEmpty { "Task" }, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (a.jobStartedMs > 0) Text(Transcriber.mmss(now - a.jobStartedMs), style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace)
        }
        Text(a.title, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (a.step.isNotEmpty()) Text(
            (if (a.stepCount > 0) "Step ${a.stepIndex}/${a.stepCount} · " else "") + a.step,
            style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (a.busy) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val m = Modifier.weight(1f).height(4.dp)
                if (est == null) LinearProgressIndicator(m) else LinearProgressIndicator(progress = { est }, modifier = m)
                Text(est?.let { "${(it * 100).toInt()}%${if (a.progress == null) "≈" else ""}" } ?: "…",
                    style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, modifier = Modifier.width(40.dp))
            }
        }
        val info = listOfNotNull(a.detail.ifEmpty { null }, eta?.let { "ETA ${Transcriber.mmss(it)}" }, a.model.ifEmpty { null })
        if (info.isNotEmpty()) Text(info.joinToString(" · "), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        a.overall?.takeIf { a.stepCount > 1 }?.let { o ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Overall", style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(44.dp))
                LinearProgressIndicator(progress = { o }, modifier = Modifier.weight(1f).height(3.dp),
                    color = Color(0xFF43A047))
                Text("${(o * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace,
                    modifier = Modifier.width(40.dp))
            }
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
