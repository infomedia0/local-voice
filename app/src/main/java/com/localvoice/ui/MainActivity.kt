package com.localvoice.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.work.*
import com.localvoice.BuildConfig
import com.localvoice.data.*
import com.localvoice.ml.*
import com.localvoice.service.RecordingService
import com.localvoice.status.*
import com.localvoice.work.SummaryWorker
import kotlinx.coroutines.*
import java.text.SimpleDateFormat
import java.util.*

private enum class Screen { HOME, DAYS, LOG }

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        scheduleDaily()
        recoverInterruptedSessions()
        setContent { MaterialTheme { App() } }
    }

    private fun scheduleDaily() {
        val now = Calendar.getInstance()
        val t = (now.clone() as Calendar).apply { set(Calendar.HOUR_OF_DAY, 18); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0) }
        if (t.before(now)) t.add(Calendar.DAY_OF_YEAR, 1)
        WorkManager.getInstance(this).enqueueUniquePeriodicWork("daily", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SummaryWorker>(1, java.util.concurrent.TimeUnit.DAYS)
                .setInitialDelay(t.timeInMillis - now.timeInMillis, java.util.concurrent.TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(SummaryWorker.KEY_DAY to true)).build())
    }

    /** A session left open by a crash/kill: close it at its last transcript line and queue its summary. */
    private fun recoverInterruptedSessions() = lifecycleScope.launch(Dispatchers.IO) {
        if (RecordingService.running) return@launch
        val dao = AppDb.get(this@MainActivity).dao()
        val open = dao.openClips()
        open.forEach { c ->
            val end = maxOf(dao.lastSegmentMs(c.id) ?: c.startMs, c.startMs)
            dao.closeClip(c.id, end)
            AppLog.e(this@MainActivity, "Recovery", "Recovered interrupted session ${ClipNames.nameOf(c)}")
        }
        if (open.isNotEmpty()) WorkManager.getInstance(this@MainActivity).enqueue(OneTimeWorkRequestBuilder<SummaryWorker>().build())
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun App() {
        val ctx = this
        val dao = remember { AppDb.get(ctx).dao() }
        val status by AppStatus.state.collectAsState()
        val prog by Progress.ui.collectAsState()
        var screen by remember { mutableStateOf(Screen.HOME) }
        var menu by remember { mutableStateOf(false) }
        var about by remember { mutableStateOf(false) }
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(Unit) { AppStatus.sampleLoop(ctx) }
        LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(500) } }
        LaunchedEffect(prog.stages, prog.finished) {
            val busy = prog.stages.isNotEmpty() && !prog.finished
            if (busy) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        LaunchedEffect(prog.finished, prog.hasError, prog.visible) {
            if (prog.visible && prog.finished && !prog.hasError) { delay(1500); Progress.dismiss() }
        }
        BackHandler(enabled = screen != Screen.HOME) { screen = Screen.HOME }

        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Column {
                        Text(when (screen) { Screen.HOME -> "Local Voice"; Screen.DAYS -> "Day summaries"; Screen.LOG -> "Log" })
                        Text("v${BuildConfig.VERSION_NAME} · on-device", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } },
                    navigationIcon = {
                        if (screen != Screen.HOME) IconButton(onClick = { screen = Screen.HOME }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    },
                    actions = {
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("Day summaries") }, onClick = { menu = false; screen = Screen.DAYS })
                                DropdownMenuItem(text = { Text("Generate today's summary") }, enabled = ModelStore.hasGemma(ctx),
                                    onClick = { menu = false; enqueueDaySummary() })
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text("Disable battery optimization") }, onClick = { menu = false; requestBatteryExemption() })
                                DropdownMenuItem(text = { Text("App settings (set Unrestricted)") }, onClick = {
                                    menu = false
                                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                                })
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text("Log") }, onClick = { menu = false; screen = Screen.LOG })
                                DropdownMenuItem(text = { Text("About") }, onClick = { menu = false; about = true })
                            }
                        }
                    },
                )
            },
            bottomBar = { StatusBar(status, now) },
        ) { pad ->
            when (screen) {
                Screen.HOME -> Home(pad, dao, status, prog, now)
                Screen.DAYS -> Days(pad, dao)
                Screen.LOG -> LogScreen(pad)
            }
        }
        if (prog.visible) ProgressDialog(prog)
        if (about) AboutDialog(status) { about = false }
    }

    private fun enqueueDaySummary() = WorkManager.getInstance(this).enqueue(
        OneTimeWorkRequestBuilder<SummaryWorker>().setInputData(workDataOf(SummaryWorker.KEY_DAY to true)).build())

    private fun requestBatteryExemption() {
        val pm = getSystemService(PowerManager::class.java)
        if (!pm.isIgnoringBatteryOptimizations(packageName))
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
    }

    // ---------------------------------------------------------------- Home

    @Composable
    private fun Home(pad: PaddingValues, dao: VoiceDao, status: StatusState, prog: ProgressUi, now: Long) {
        val ctx = this
        val clips by dao.clips().collectAsState(emptyList())
        var whisperOk by remember { mutableStateOf(ModelStore.hasWhisper(ctx)) }
        var gemmaOk by remember { mutableStateOf(ModelStore.hasGemma(ctx)) }
        var importing by remember { mutableStateOf<String?>(null) }
        var showModels by remember { mutableStateOf(!(whisperOk && gemmaOk)) }
        var stopDialog by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()

        val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (it[Manifest.permission.RECORD_AUDIO] == true) RecordingService.start(ctx)
        }
        fun importer(dest: java.io.File, label: String, done: () -> Unit) = { u: Uri? ->
            if (u != null) {
                importing = label
                scope.launch(Dispatchers.IO) {
                    runCatching { ModelStore.import(ctx, u, dest) }
                        .onSuccess { AppLog.i(ctx, "Models", "Imported $label: ${ModelStore.run { if (label == "Whisper") whisperName(ctx) else gemmaName(ctx) }}") }
                        .onFailure { AppLog.e(ctx, "Models", "Import $label failed", it) }
                    withContext(Dispatchers.Main) { importing = null; done() }
                }
            }
        }
        val pickWhisper = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(),
            importer(ModelStore.whisperFile(ctx), "Whisper") { whisperOk = ModelStore.hasWhisper(ctx) })
        val pickGemma = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(),
            importer(ModelStore.gemmaFile(ctx), "Gemma") { gemmaOk = ModelStore.hasGemma(ctx) })
        val pickTest = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? ->
            if (u != null) {
                val name = u.lastPathSegment?.substringAfterLast('/') ?: "file"
                scope.launch(Dispatchers.Default) { runCatching { FileTranscriber.run(ctx, u, name, gemmaOk) } }
            }
        }

        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                if (showModels) {
                    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Models", style = MaterialTheme.typography.titleSmall)
                        Text("Whisper: ${ModelStore.whisperName(ctx)}", style = MaterialTheme.typography.bodySmall)
                        Text("Gemma: ${ModelStore.gemmaName(ctx)}", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { pickWhisper.launch(arrayOf("*/*")) }) { Text(if (whisperOk) "Replace Whisper" else "Import Whisper") }
                            OutlinedButton(onClick = { pickGemma.launch(arrayOf("*/*")) }) { Text(if (gemmaOk) "Replace Gemma" else "Import Gemma") }
                        }
                        importing?.let { Text("Importing $it…", style = MaterialTheme.typography.bodySmall); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                        if (whisperOk && gemmaOk) TextButton(onClick = { showModels = false }) { Text("Done") }
                    } }
                } else TextButton(onClick = { showModels = true }) { Text("Models ✓  (change)") }
            }
            item { RecordCard(status.rec, now, whisperOk,
                onStart = { perms.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)) },
                onStop = { stopDialog = true }) }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(enabled = whisperOk, onClick = { pickTest.launch(arrayOf("audio/*", "video/*")) }) { Text("Test with audio file") }
                    if (prog.stages.isNotEmpty() && !prog.visible) TextButton(onClick = { Progress.show() }) { Text("Show progress") }
                }
            }
            item { Text("Recordings", style = MaterialTheme.typography.titleMedium) }
            if (clips.isEmpty()) item { Text("No recordings yet.", style = MaterialTheme.typography.bodySmall) }
            items(clips, key = { it.id }) { c -> ClipCard(c, dao, status.rec) }
        }

        if (stopDialog) {
            val rec = status.rec
            var name by remember { mutableStateOf(rec?.name ?: "") }
            AlertDialog(
                onDismissRequest = { stopDialog = false },
                title = { Text("Stop recording?") },
                text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("The last chunk is transcribed, then Gemma writes the summary.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Recording name") })
                } },
                confirmButton = { Button(onClick = { stopDialog = false; RecordingService.stop(ctx, name) }) { Text("Stop & save") } },
                dismissButton = { TextButton(onClick = { stopDialog = false }) { Text("Keep recording") } },
            )
        }
    }

    // ---------------------------------------------------------------- Recording card + phase indicator

    @Composable
    private fun RecordCard(rec: Rec?, now: Long, whisperOk: Boolean, onStart: () -> Unit, onStop: () -> Unit) {
        if (rec == null) {
            Button(onClick = onStart, enabled = whisperOk, modifier = Modifier.fillMaxWidth().height(56.dp),
                colors = ButtonDefaults.buttonColors(containerColor = RecRed)) {
                Text(if (whisperOk) "●  Start recording" else "Import a Whisper model to record", fontWeight = FontWeight.SemiBold)
            }
            return
        }
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = RecRed.copy(alpha = 0.08f))) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (rec.stage == RecStage.RECORDING) PulsingDot(12)
                    Column(Modifier.weight(1f)) {
                        Text(rec.name, style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace)
                        Text(when (rec.stage) {
                            RecStage.RECORDING -> "Recording · next chunk in ${(30 * (1 - rec.nextChunkFrac)).toInt()}s"
                            RecStage.FINALIZING -> "Finishing transcription…"
                            RecStage.SUMMARIZING -> "Summarizing with Gemma…"
                            RecStage.DONE -> "Saved"
                            RecStage.FAILED -> "Failed: ${rec.message}"
                        }, style = MaterialTheme.typography.bodySmall)
                    }
                    Text(Transcriber.mmss((rec.endMs ?: now) - rec.startMs), style = MaterialTheme.typography.headlineSmall,
                        fontFamily = FontFamily.Monospace)
                }
                if (rec.stage == RecStage.RECORDING) LevelMeter(rec.level, Modifier.fillMaxWidth())
                PhaseStepper(rec)
                Text("Chunks: ${rec.chunksDone}/${rec.chunksSent} transcribed", style = MaterialTheme.typography.labelSmall)
                if (rec.stage == RecStage.RECORDING)
                    Button(onClick = onStop, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = RecRed)) {
                        Text("■  Stop") }
            }
        }
    }

    private enum class Ph { PENDING, ACTIVE, DONE, ERROR }

    @Composable
    private fun PhaseStepper(r: Rec) {
        val st = r.stage
        val phases = listOf(
            "Record" to when (st) { RecStage.RECORDING -> Ph.ACTIVE; else -> Ph.DONE },
            "Transcribe" to when (st) {
                RecStage.RECORDING -> if (r.whisperBusy) Ph.ACTIVE else if (r.chunksDone > 0) Ph.DONE else Ph.PENDING
                RecStage.FINALIZING -> Ph.ACTIVE
                RecStage.FAILED -> if (r.summaryProgress == null && r.chunksDone < r.chunksSent) Ph.ERROR else Ph.DONE
                else -> Ph.DONE },
            "Summarize" to when (st) {
                RecStage.SUMMARIZING -> Ph.ACTIVE; RecStage.DONE -> Ph.DONE
                RecStage.FAILED -> if (r.summaryProgress != null || r.chunksDone >= r.chunksSent) Ph.ERROR else Ph.PENDING
                else -> Ph.PENDING },
            "Saved" to when (st) { RecStage.DONE -> Ph.DONE; else -> Ph.PENDING },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            phases.forEachIndexed { i, (label, ph) ->
                val (bg, fg) = when (ph) {
                    Ph.ACTIVE -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.onPrimary
                    Ph.DONE -> Color(0xFF43A047) to Color.White
                    Ph.ERROR -> RecRed to Color.White
                    Ph.PENDING -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
                }
                Surface(color = bg, shape = RoundedCornerShape(50), modifier = Modifier.weight(1f)) {
                    Column(Modifier.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${if (ph == Ph.DONE) "✓" else "${i + 1}"} $label", color = fg, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }
        }
        if (st == RecStage.SUMMARIZING) {
            val p = r.summaryProgress
            if (p == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
        }
        if (st == RecStage.FINALIZING) LinearProgressIndicator(Modifier.fillMaxWidth())
    }

    // ---------------------------------------------------------------- Clip card

    @Composable
    private fun ClipCard(c: Clip, dao: VoiceDao, live: Rec?) {
        var open by rememberSaveable(c.id) { mutableStateOf(false) }
        var showTranscript by rememberSaveable(c.id) { mutableStateOf(false) }
        var rename by remember { mutableStateOf(false) }
        var confirmDelete by remember { mutableStateOf(false) }
        val count by dao.segmentCount(c.id).collectAsState(0)
        val scope = rememberCoroutineScope()
        val fmt = remember { SimpleDateFormat("EEE d MMM HH:mm", Locale.getDefault()) }
        val tfmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
        val isLive = live?.clipId == c.id && live.stage != RecStage.DONE
        val state = when {
            isLive -> when (live!!.stage) {
                RecStage.RECORDING -> "● recording"; RecStage.FINALIZING -> "transcribing…"
                RecStage.SUMMARIZING -> "summarizing…"; RecStage.FAILED -> "failed"; else -> "" }
            c.endMs == null -> "interrupted"
            c.summary == null -> "summary pending"
            else -> ""
        }
        // Collapsed: title + info; tap anywhere to expand. Expanded: only the caret collapses it.
        Card(Modifier.fillMaxWidth().then(if (!open) Modifier.clickable { open = true } else Modifier)) {
          Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(ClipNames.nameOf(c), style = MaterialTheme.typography.titleSmall, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                if (state.isNotEmpty()) Text(state, style = MaterialTheme.typography.labelSmall,
                    color = if (state.startsWith("●")) RecRed else MaterialTheme.colorScheme.primary)
                IconButton(onClick = { open = !open }) {
                    Icon(if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = if (open) "Collapse" else "Expand")
                }
            }
            val dur = (c.endMs ?: System.currentTimeMillis()) - c.startMs
            Text("${fmt.format(Date(c.startMs))} · ${Transcriber.mmss(dur)} · $count lines" +
                    if (!open && c.summary != null && c.summary != "(no speech)") " · summary ready" else "",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (open) Column(Modifier.padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                HorizontalDivider()
                when (val sum = c.summary) {
                    null -> Text("No summary yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> MarkdownText(sum)
                }
                Row {
                    TextButton(onClick = { showTranscript = !showTranscript }) { Text(if (showTranscript) "Hide transcript" else "Show transcript") }
                    TextButton(onClick = { rename = true }) { Text("Rename") }
                    Spacer(Modifier.weight(1f))
                    TextButton(enabled = !isLive, onClick = { confirmDelete = true },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Delete") }
                }
                if (showTranscript) {
                    val segs by dao.segmentsFlow(c.id).collectAsState(emptyList())
                    Text(if (segs.isEmpty()) "No transcript yet." else segs.joinToString("\n") { "[${tfmt.format(Date(it.absStartMs))}] ${it.text}" },
                        style = MaterialTheme.typography.bodySmall)
                }
            }
          }
        }
        if (confirmDelete) AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete recording?") },
            text = { Text("\"${ClipNames.nameOf(c)}\" — its audio file, transcript and summary are permanently deleted. This cannot be undone.") },
            confirmButton = { Button(colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error), onClick = {
                confirmDelete = false
                scope.launch(Dispatchers.IO) {
                    if (!c.path.startsWith("import:")) java.io.File(c.path).delete()
                    dao.deleteSegments(c.id); dao.deleteClip(c.id)
                    AppLog.i(this@MainActivity, "Recordings", "Deleted ${ClipNames.nameOf(c)}")
                }
            }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } })
        if (rename) {
            var name by remember { mutableStateOf(ClipNames.nameOf(c)) }
            AlertDialog(onDismissRequest = { rename = false }, title = { Text("Rename recording") },
                text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true) },
                confirmButton = { Button(onClick = {
                    rename = false
                    val n = name.trim().ifEmpty { ClipNames.display(c.startMs) }
                    scope.launch(Dispatchers.IO) { dao.rename(c.id, n) }
                }) { Text("Save") } },
                dismissButton = { TextButton(onClick = { rename = false }) { Text("Cancel") } })
        }
    }

    // ---------------------------------------------------------------- Extra screens

    @Composable
    private fun Days(pad: PaddingValues, dao: VoiceDao) {
        val days by dao.daySummaries().collectAsState(emptyList())
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Button(enabled = ModelStore.hasGemma(this@MainActivity), onClick = { enqueueDaySummary() }) { Text("Generate today's summary") }
                Text("Also runs automatically every day at 18:00.", style = MaterialTheme.typography.bodySmall)
            }
            if (days.isEmpty()) item { Text("No day summaries yet.") }
            items(days, key = { it.day }) { d ->
                Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                    Text(d.day, style = MaterialTheme.typography.titleMedium); MarkdownText(d.text)
                } }
            }
        }
    }

    @Composable
    private fun LogScreen(pad: PaddingValues) {
        var lines by remember { mutableStateOf(AppLog.read(this@MainActivity).reversed()) }
        Column(Modifier.padding(pad).fillMaxSize().padding(horizontal = 12.dp)) {
            Row { TextButton(onClick = { lines = AppLog.read(this@MainActivity).reversed() }) { Text("Refresh") }
                TextButton(onClick = { AppLog.clear(this@MainActivity); lines = emptyList() }) { Text("Clear") } }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(lines) { l -> Text(l, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace,
                    color = if (" E/" in l) RecRed else MaterialTheme.colorScheme.onSurface) }
            }
        }
    }

    @Composable
    private fun AboutDialog(s: StatusState, onClose: () -> Unit) = AlertDialog(
        onDismissRequest = onClose, title = { Text("Local Voice v${BuildConfig.VERSION_NAME}") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Build ${BuildConfig.VERSION_CODE} · ${BuildConfig.BUILD_TYPE}")
            Text("Whisper: ${s.whisperModel}"); Text("Gemma: ${s.gemmaModel}")
            Text("All processing on-device. The app has no INTERNET permission.", style = MaterialTheme.typography.bodySmall)
        } },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } })

    @Composable
    fun ProgressDialog(ui: ProgressUi) {
        AlertDialog(
            onDismissRequest = { Progress.dismiss() },
            title = { Text(ui.title, maxLines = 1) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                ui.stages.forEach { st ->
                    Column {
                        val icon = when (st.state) { StageState.DONE -> "✓ "; StageState.ERROR -> "✗ "; else -> "" }
                        Text(icon + st.label, style = MaterialTheme.typography.titleSmall)
                        val m = Modifier.fillMaxWidth()
                        when (st.state) {
                            StageState.PENDING -> LinearProgressIndicator(progress = { 0f }, modifier = m)
                            StageState.RUNNING -> if (st.fraction == null) LinearProgressIndicator(m)
                                else LinearProgressIndicator(progress = { st.fraction }, modifier = m)
                            StageState.DONE -> LinearProgressIndicator(progress = { 1f }, modifier = m)
                            StageState.ERROR -> LinearProgressIndicator(progress = { 1f }, modifier = m, color = MaterialTheme.colorScheme.error)
                        }
                        if (st.detail.isNotEmpty()) Text(st.detail, style = MaterialTheme.typography.bodySmall)
                    }
                } } },
            confirmButton = { TextButton(onClick = { Progress.dismiss() }) { Text(if (ui.finished) "Close" else "Hide (keeps running)") } },
        )
    }
}
