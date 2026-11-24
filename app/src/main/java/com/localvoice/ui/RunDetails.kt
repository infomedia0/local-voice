package com.localvoice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.localvoice.data.RunStats

private fun secs(ms: Long) = when {
    ms <= 0 -> "—"
    ms < 10_000 -> "%.2f s".format(ms / 1000.0)
    ms < 120_000 -> "%.1f s".format(ms / 1000.0)
    else -> "%d min %02d s".format(ms / 60_000, ms / 1000 % 60)
}
private fun num(n: Int) = "%,d".format(n)

/** "Run details": how this recording was processed — models, time per phase (incl. model load), speeds. */
@Composable
fun RunDetails(s: RunStats?) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (s == null) {
            Text("No run details for this recording (it was processed before run tracking was added).",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return
        }
        Section("Source") {
            Row2("Type", if (s.source == "import") "Imported file" else "Live recording")
            s.sourceFile?.let { Row2("File", it, mono = true) }
            Row2("Audio length", com.localvoice.data.ClipNames.offset(s.audioMs))
        }
        Section("Transcription · Whisper", total = s.transcribeTotalMs) {
            Row2("Model", s.whisperModel.ifEmpty { "—" }, mono = true)
            if (s.whisperThreads > 0) Row2("CPU threads", "${s.whisperThreads}")
            Row2("Model load", secs(s.whisperLoadMs))
            Row2("Transcribing", secs(s.transcribeMs))
            if (s.transcribeMs > 0 && s.audioMs > 0) {
                val audioSpeech = if (s.source == "live" && s.chunks > 0) s.audioMs * s.speechChunks / s.chunks else s.audioMs
                Row2("Speed", "%.1f× realtime · RTF %.3f".format(audioSpeech.toDouble() / s.transcribeMs, s.transcribeMs.toDouble() / audioSpeech))
                Row2("Ingestion", "%.1f s of audio per second".format(audioSpeech / 1000.0 / (s.transcribeMs / 1000.0)))
            }
            Row2("Chunks", "${s.chunks} × 30 s" + if (s.source == "live") " · ${s.speechChunks} with speech" else "")
            Row2("Transcript lines", num(s.lines))
        }
        Section("Summary · Gemma", total = s.summaryTotalMs) {
            if (s.gemmaModel == null) { Row2("Status", s.summaryStatus.ifEmpty { "not run yet" }); return@Section }
            Row2("Model", s.gemmaModel, mono = true)
            Row2("Backend", listOfNotNull(s.gemmaBackend, if (s.mtp) "MTP on" else null).joinToString(" · "))
            Row2("Model load", if (s.gemmaLoadMs > 0) secs(s.gemmaLoadMs) else "already loaded")
            Row2("Summarizing", secs(s.summaryMs) + " · ${s.gemmaCalls} call${if (s.gemmaCalls == 1) "" else "s"}")
            if (s.prefillTokens > 0) Row2("Prefill (input)", "${num(s.prefillTokens)} tok · %.0f tok/s".format(s.prefillTps))
            if (s.decodeTokens > 0) Row2("Decode (output)", "${num(s.decodeTokens)} tok · %.1f tok/s".format(s.decodeTps))
            if (s.ttftMs > 0) Row2("Time to first token", secs(s.ttftMs) + if (s.gemmaCalls > 1) " (avg)" else "")
            if (s.summaryStatus.isNotEmpty() && s.summaryStatus != "done") Row2("Status", s.summaryStatus)
        }
        val total = s.transcribeTotalMs + s.summaryTotalMs
        if (total > 0) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Total processing", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(secs(total), style = MaterialTheme.typography.labelLarge, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun Section(title: String, total: Long? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (total != null && total > 0) Text(secs(total), style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.primary)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        content()
    }
}

@Composable
private fun Row2(label: String, value: String, mono: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(130.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, fontFamily = if (mono) FontFamily.Monospace else null,
            textAlign = TextAlign.End, modifier = Modifier.weight(1f))
    }
}
