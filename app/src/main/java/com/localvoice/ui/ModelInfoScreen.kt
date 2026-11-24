package com.localvoice.ui

import android.app.ActivityManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.StatFs
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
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

/** A downloadable model suggested for this app. */
data class ModelInfo(val file: String, val size: String, val note: String, val tag: String = "", val url: String)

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
    ModelInfo("gemma-4-E4B-it.litertlm", "3.5 GB", "Higher quality summaries, slower. Needs more memory.", "Quality", GEMMA_E4B + "gemma-4-E4B-it.litertlm"),
)

/** Project / source links shown under each model type. */
data class RepoLink(val title: String, val note: String, val url: String)

val WHISPER_LINKS = listOf(
    RepoLink("GitHub · ggml-org/whisper.cpp", "Speech-to-text engine built into this app", "https://github.com/ggml-org/whisper.cpp"),
    RepoLink("Hugging Face · ggerganov/whisper.cpp", "All Whisper model files (.bin)", "https://huggingface.co/ggerganov/whisper.cpp"),
)
val GEMMA_LINKS = listOf(
    RepoLink("GitHub · google-ai-edge/LiteRT-LM", "On-device runtime that runs Gemma in this app", "https://github.com/google-ai-edge/LiteRT-LM"),
    RepoLink("GitHub · google-deepmind/gemma", "Gemma models by Google DeepMind", "https://github.com/google-deepmind/gemma"),
    RepoLink("Hugging Face · litert-community", "All LiteRT-LM model files (.litertlm)", "https://huggingface.co/litert-community"),
)

/** ⋮ → "Models": this phone's specs plus the recommended downloads. */
@Composable
fun ModelInfoScreen(pad: PaddingValues) {
    val ctx = LocalContext.current
    val rev by ModelImports.revision.collectAsState()
    val device = remember {
        val mi = ActivityManager.MemoryInfo().also { ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val st = StatFs(ctx.filesDir.path)
        DeviceSpec(
            name = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}",
            soc = if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}".trim() else Build.HARDWARE,
            cores = Runtime.getRuntime().availableProcessors(),
            ramGb = mi.totalMem / 1e9,
            freeGb = st.availableBytes / 1e9,
            android = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        )
    }
    LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Your device", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spec("Phone", device.name); Spec("Chip", device.soc); Spec("CPU cores", "${device.cores}")
                    Spec("Memory", "%.0f GB".format(device.ramGb)); Spec("Free storage", "%.0f GB".format(device.freeGb)); Spec("System", device.android)
                    Spacer(Modifier.height(6.dp))
                    Text(device.advice(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        ModelKind.entries.forEach { kind ->
            item(key = kind.name) {
                val current = remember(rev) { if (kind.has(ctx)) kind.name(ctx) else "" }
                ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            IconBadge(kind, 40)
                            Column {
                                Text(kind.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text("Recommended downloads · ${kind.ext}", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        (if (kind == ModelKind.WHISPER) WHISPER_MODELS else GEMMA_MODELS).forEach { m ->
                            CatalogRow(m, inUse = current.equals(m.file, ignoreCase = true))
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text("Project & source", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        (if (kind == ModelKind.WHISPER) WHISPER_LINKS else GEMMA_LINKS).forEach { RepoRow(it) }
                    }
                }
            }
        }
        item {
            Text("Links open the download page in your browser (the app itself has no internet access). " +
                "After downloading, import the file from the Models card on the Home screen.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private data class DeviceSpec(val name: String, val soc: String, val cores: Int, val ramGb: Double, val freeGb: Double, val android: String) {
    fun advice(): String = when {
        ramGb >= 11 -> "Plenty of memory: every model listed fits. Gemma E2B is fastest; E4B gives higher quality summaries."
        ramGb >= 7 -> "Gemma E2B is the safe choice; E4B may work but leaves little headroom while recording."
        else -> "Limited memory: use Whisper base/tiny and Gemma E2B."
    } + if (freeGb < 5) " Storage is low — free some space before importing a Gemma model." else ""
}

@Composable
private fun Spec(label: String, value: String) = Row(Modifier.fillMaxWidth()) {
    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(110.dp))
    Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
}

@Composable
private fun RepoRow(r: RepoLink) {
    val ctx = LocalContext.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
        .clickable { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.url))) } }
        .padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(r.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
            Text(r.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(r.url.removePrefix("https://"), style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(painterResource(R.drawable.ic_open_in_new), contentDescription = "Open ${r.title}",
            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 8.dp).size(20.dp))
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
