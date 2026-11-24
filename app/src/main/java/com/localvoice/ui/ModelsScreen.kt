package com.localvoice.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.localvoice.R
import com.localvoice.data.ModelStore
import com.localvoice.status.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

data class ModelInfo(val file: String, val size: String, val note: String, val tag: String = "", val url: String)

enum class ModelKind(val title: String, val subtitle: String, val ext: String, @DrawableRes val icon: Int) {
    WHISPER("Speech to text", "whisper.cpp · transcribes your audio", ".bin", R.drawable.ic_stat_mic),
    GEMMA("Summaries", "Gemma 4 · LiteRT-LM · writes the summary", ".litertlm", R.drawable.ic_sparkle);

    fun file(c: Context): File = if (this == WHISPER) ModelStore.whisperFile(c) else ModelStore.gemmaFile(c)
    fun name(c: Context): String = if (this == WHISPER) ModelStore.whisperName(c) else ModelStore.gemmaName(c)
    fun has(c: Context) = file(c).length() > 0
    val catalog get() = if (this == WHISPER) WHISPER_MODELS else GEMMA_MODELS
}

private const val WHISPER_REPO = "https://huggingface.co/ggerganov/whisper.cpp/blob/main/"
private const val GEMMA_E2B = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/blob/main/"
private const val GEMMA_E4B = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/blob/main/"

val WHISPER_MODELS = listOf(
    ModelInfo("ggml-small.en-q8_0.bin", "252 MB", "Best balance of accuracy and speed for English on this phone.", "Recommended", WHISPER_REPO + "ggml-small.en-q8_0.bin"),
    ModelInfo("ggml-base.en-q8_0.bin", "77 MB", "Roughly 2–3× faster than small, slightly less accurate. Good for all-day live use.", "Faster", WHISPER_REPO + "ggml-base.en-q8_0.bin"),
    ModelInfo("ggml-tiny.en-q8_0.bin", "41 MB", "Fastest, noticeably less accurate. Handy to check the pipeline.", "Fastest", WHISPER_REPO + "ggml-tiny.en-q8_0.bin"),
    ModelInfo("ggml-small-q8_0.bin", "252 MB", "Multilingual small (the app currently transcribes as English).", "Multilingual", WHISPER_REPO + "ggml-small-q8_0.bin"),
    ModelInfo("ggml-large-v3-turbo-q5_0.bin", "547 MB", "Most accurate here, much slower. Best for imported files, not live.", "Accurate", WHISPER_REPO + "ggml-large-v3-turbo-q5_0.bin"),
)
val GEMMA_MODELS = listOf(
    ModelInfo("gemma-4-E2B-it.litertlm", "2.5 GB", "Fast summaries (Google: ~3× prefill, ~2.4× decode vs E4B on GPU).", "Recommended", GEMMA_E2B + "gemma-4-E2B-it.litertlm"),
    ModelInfo("gemma-4-E4B-it.litertlm", "3.5 GB", "Higher quality summaries, slower. Fits easily in 16 GB RAM.", "Quality", GEMMA_E4B + "gemma-4-E4B-it.litertlm"),
)

/** Model import state shared across screens; [revision] bumps after every successful import. */
object ModelImports {
    data class Job(val copied: Long = 0, val total: Long? = null, val error: String? = null, val fileName: String = "")
    private val _jobs = MutableStateFlow<Map<ModelKind, Job>>(emptyMap()); val jobs: StateFlow<Map<ModelKind, Job>> = _jobs
    private val _rev = MutableStateFlow(0); val revision: StateFlow<Int> = _rev

    fun start(c: Context, kind: ModelKind, uri: Uri) {
        val (name, size) = ModelStore.describe(c, uri)
        if (name != null && !name.endsWith(kind.ext, ignoreCase = true)) {
            _jobs.update { it + (kind to Job(error = "\"$name\" is not a ${kind.ext} file", fileName = name)) }; return
        }
        _jobs.update { it + (kind to Job(0, size, fileName = name ?: "")) }
        AppStatus.put("import-${kind.name}", Activity(title = name ?: kind.title, task = "Importing model", step = "Copying into app storage", busy = true))
        Jobs.scope.launch {
            runCatching {
                ModelStore.import(c, uri, kind.file(c)) { done, total ->
                    _jobs.update { it + (kind to Job(done, total, fileName = name ?: "")) }
                    AppStatus.put("import-${kind.name}", Activity(title = name ?: kind.title, task = "Importing model",
                        step = "Copying into app storage", busy = true, progress = total?.let { t -> (done.toFloat() / t).coerceIn(0f, 1f) },
                        detail = "${done shr 20} / ${total?.shr(20) ?: "?"} MB"))
                }
            }.onSuccess {
                AppLog.i(c, "Models", "Imported ${kind.name}: ${kind.name(c)}")
                _jobs.update { it - kind }; _rev.update { it + 1 }
            }.onFailure { t ->
                AppLog.e(c, "Models", "Import ${kind.name} failed", t)
                _jobs.update { it + (kind to Job(error = t.message ?: "Import failed", fileName = name ?: "")) }
            }
            AppStatus.remove("import-${kind.name}")
        }
    }
    fun dismissError(kind: ModelKind) = _jobs.update { it - kind }
}

/** Home-screen model picker: one card, collapsible; expanded shows both models with status, import and downloads. */
@Composable
fun ModelsPanel(status: StatusState) {
    val ctx = LocalContext.current
    val jobs by ModelImports.jobs.collectAsState()
    val rev by ModelImports.revision.collectAsState()
    val ready = remember(rev, jobs) { ModelKind.entries.all { it.has(ctx) } }
    var open by rememberSaveable { mutableStateOf(!ready) }
    LaunchedEffect(jobs) { if (jobs.isNotEmpty()) open = true }
    ElevatedCard(Modifier.fillMaxWidth().animateContentSize(), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (ready) "Models" else "Set up your models", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("On-device · nothing leaves this phone", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (open) "Collapse models" else "Expand models")
            }
            if (!open) {
                ModelKind.entries.forEach { k -> ModelSummaryRow(k, status, rev, jobs[k]) }
            } else {
                ModelKind.entries.forEachIndexed { i, k ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    val loaded = if (k == ModelKind.WHISPER) status.whisperLoaded > 0 else status.gemmaBackend.isNotEmpty()
                    ModelCard(k, jobs[k], loaded, if (k == ModelKind.GEMMA) status.gemmaBackend else "", rev)
                }
            }
        }
    }
}

@Composable
private fun ModelSummaryRow(k: ModelKind, status: StatusState, rev: Int, job: ModelImports.Job?) {
    val ctx = LocalContext.current
    val has = remember(rev, job) { k.has(ctx) }
    val loaded = if (k == ModelKind.WHISPER) status.whisperLoaded > 0 else status.gemmaBackend.isNotEmpty()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        IconBadge(k, 36)
        Column(Modifier.weight(1f)) {
            Text(k.title, style = MaterialTheme.typography.labelLarge)
            Text(if (has) remember(rev) { k.name(ctx) } else "Not set", style = MaterialTheme.typography.bodySmall,
                fontFamily = if (has) FontFamily.Monospace else null, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (has) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
        }
        StatusChip(statusOf(has, loaded, job != null && job.error == null, if (k == ModelKind.GEMMA) status.gemmaBackend else ""))
    }
}

@Composable
private fun statusOf(has: Boolean, loaded: Boolean, importing: Boolean, backend: String): Pair<String, Color> = when {
    importing -> "Importing" to MaterialTheme.colorScheme.tertiary
    !has -> "Not set" to MaterialTheme.colorScheme.error
    loaded -> (if (backend.isNotEmpty()) "Running · $backend" else "Running") to Color(0xFF2E7D32)
    else -> "Ready" to Color(0xFF2E7D32)
}

@Composable
private fun IconBadge(kind: ModelKind, size: Int) =
    Box(Modifier.size(size.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
        Icon(painterResource(kind.icon), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size((size * 0.55f).dp))
    }

@Composable
private fun ModelCard(kind: ModelKind, job: ModelImports.Job?, loaded: Boolean, backend: String, rev: Int) {
    val ctx = LocalContext.current
    val has = remember(rev, job) { kind.has(ctx) }
    val current = remember(rev, job) { kind.name(ctx) }
    val file = kind.file(ctx)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? ->
        if (u != null) ModelImports.start(ctx, kind, u)
    }
    val importing = job != null && job.error == null
    var showDownloads by rememberSaveable(kind.name) { mutableStateOf(!has) }
    run {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Header: icon badge, role, status chip
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                IconBadge(kind, 44)
                Column(Modifier.weight(1f)) {
                    Text(kind.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(kind.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                StatusChip(statusOf(has, loaded, importing, backend))
            }
            // Current file panel
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Current model", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (has) {
                    Text(current, style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                    val fmt = remember { SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()) }
                    Text("${humanBytes(file.length())} · imported ${fmt.format(Date(file.lastModified()))}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else Text("No model yet — choose a ${kind.ext} file to get started.", style = MaterialTheme.typography.bodyMedium)
            }
            if (importing) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val p = job.total?.let { (job.copied.toFloat() / it).coerceIn(0f, 1f) }
                Text("Copying ${job.fileName}", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (p == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                Text("${humanBytes(job.copied)}${job.total?.let { " of ${humanBytes(it)}" } ?: ""}" + (p?.let { " · ${(it * 100).toInt()}%" } ?: ""),
                    style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
            }
            job?.error?.let { e ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.errorContainer).padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(e, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = { ModelImports.dismissError(kind) }) { Text("OK") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (has) FilledTonalButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !importing, modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)) { Text("Replace model") }
                else Button(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !importing, modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)) { Text("Choose ${kind.ext} file", fontWeight = FontWeight.SemiBold) }
                OutlinedButton(onClick = { showDownloads = !showDownloads }, shape = RoundedCornerShape(12.dp)) {
                    Text(if (showDownloads) "Hide downloads" else "Downloads") }
            }
            if (showDownloads) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Recommended downloads", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                kind.catalog.forEach { m -> CatalogRow(m, inUse = has && current.equals(m.file, ignoreCase = true)) }
            }
        }
    }
}

@Composable
private fun CatalogRow(m: ModelInfo, inUse: Boolean) {
    val ctx = LocalContext.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
        .background(if (inUse) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else Color.Transparent)
        .clickable { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(m.url))) } }
        .padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(m.file, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (inUse) StatusChip("In use" to MaterialTheme.colorScheme.primary)
                else if (m.tag.isNotEmpty()) StatusChip(m.tag to if (m.tag == "Recommended") Color(0xFF2E7D32) else MaterialTheme.colorScheme.secondary)
            }
            Text("${m.size} · ${m.note}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(painterResource(R.drawable.ic_open_in_new), contentDescription = "Open download page",
            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 8.dp).size(20.dp))
    }
}

@Composable
fun StatusChip(p: Pair<String, Color>) {
    Surface(color = p.second.copy(alpha = 0.15f), shape = RoundedCornerShape(50)) {
        Text(p.first, color = p.second, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
    }
}

fun humanBytes(b: Long): String = when {
    b >= 1L shl 30 -> "%.2f GB".format(b / (1L shl 30).toDouble())
    b >= 1L shl 20 -> "%.0f MB".format(b / (1L shl 20).toDouble())
    else -> "${b / 1024} KB"
}
