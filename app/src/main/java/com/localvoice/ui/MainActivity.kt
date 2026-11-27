package com.localvoice.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.work.*
import com.localvoice.BuildConfig
import com.localvoice.R
import com.localvoice.data.*
import com.localvoice.ml.*
import com.localvoice.service.RecordingService
import com.localvoice.service.WatchdogReceiver
import com.localvoice.status.*
import com.localvoice.work.SummaryWorker
import com.localvoice.work.DayReports
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.*

private enum class Screen { HOME, DAYS, LOG, ABOUT, MODEL_INFO }

private data class PendingImport(val uri: Uri, val name: String, val durationMs: Long?, val sizeBytes: Long?)

private fun humanDuration(ms: Long): String {
    val s = ms / 1000
    return when {
        s >= 3600 -> "${s / 3600} h ${s / 60 % 60} min"
        s >= 60 -> "${s / 60} min${if (s % 60 != 0L) " ${s % 60} s" else ""}"
        else -> "$s s"
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        val systemDark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        applySystemBars(ThemePref.get(this) ?: systemDark)
        super.onCreate(b)
        cancelLegacyDailyJob()
        recoverInterruptedSessions()
        setContent {
            var dark by remember { mutableStateOf(ThemePref.get(this) ?: systemDark) }
            LaunchedEffect(dark) { applySystemBars(dark) }
            AppTheme(dark) { App(dark) { dark = it; ThemePref.set(this, it) } }
        }
    }

    /** Status/nav bar icons must contrast with our bars (Android 15 draws edge-to-edge): dark icons on light, light on dark. */
    private fun applySystemBars(dark: Boolean) {
        val t = android.graphics.Color.TRANSPARENT
        val style = if (dark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t)
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(if (dark) 0xFF111318.toInt() else 0xFFFBF8FF.toInt()))
    }

    /** Daily summary is manual-only (⋮ → Daily summary); remove the 18:00 job older versions scheduled. */
    private fun cancelLegacyDailyJob() = WorkManager.getInstance(this).cancelUniqueWork("daily")

    /** A session left open by a crash/kill: close it at its last transcript line and queue its summary. */
    private fun recoverInterruptedSessions() = lifecycleScope.launch(Dispatchers.IO) {
        if (RecordingService.running) return@launch
        val dao = AppDb.get(this@MainActivity).dao()
        val importing = Progress.ui.value.takeIf { it.running }?.clipId
        val open = dao.openClips().filter { it.id != importing }
        open.forEach { c ->
            val end = maxOf(dao.lastSegmentMs(c.id) ?: c.startMs, c.startMs)
            dao.closeClip(c.id, end)
            AppLog.e(this@MainActivity, "Recovery", "Recovered interrupted session ${ClipNames.nameOf(c)}")
        }
        // Also covers summaries left unfinished by Exit app or a crash.
        if ((open.isNotEmpty() || dao.unsummarized().isNotEmpty()) && ModelStore.hasGemma(this@MainActivity))
            WorkManager.getInstance(this@MainActivity).enqueue(OneTimeWorkRequestBuilder<SummaryWorker>().addTag(SummaryWorker.TAG_ONESHOT).build())
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun App(dark: Boolean, setDark: (Boolean) -> Unit) {
        val ctx = this
        val dao = remember { AppDb.get(ctx).dao() }
        val status by AppStatus.state.collectAsState()
        val prog by Progress.ui.collectAsState()
        var screen by remember { mutableStateOf(Screen.HOME) }
        var menu by remember { mutableStateOf(false) }
        var confirmExit by remember { mutableStateOf(false) }
        var exiting by remember { mutableStateOf(false) }
        val exitScope = rememberCoroutineScope()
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
                        Text(when (screen) { Screen.HOME -> "Local Voice"; Screen.DAYS -> "Daily summaries"; Screen.LOG -> "Log"; Screen.ABOUT -> "About"; Screen.MODEL_INFO -> "Models" })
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
                                DropdownMenuItem(text = { Text("Daily summary") }, onClick = {
                                    menu = false; screen = Screen.DAYS
                                    Jobs.scope.launch { DayReports.generate(applicationContext) }
                                })
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text("Disable battery optimization") }, onClick = { menu = false; requestBatteryExemption() })
                                DropdownMenuItem(text = { Text("App settings (set Unrestricted)") }, onClick = {
                                    menu = false
                                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                                })
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text("Models") },
                                    onClick = { menu = false; screen = Screen.MODEL_INFO })
                                DropdownMenuItem(text = { Text(if (dark) "Light theme" else "Dark theme") },
                                    onClick = { menu = false; setDark(!dark) })
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text("Log") }, onClick = { menu = false; screen = Screen.LOG })
                                DropdownMenuItem(text = { Text("About") }, onClick = { menu = false; screen = Screen.ABOUT })
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text("Exit app", color = MaterialTheme.colorScheme.error) },
                                    onClick = { menu = false; confirmExit = true })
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
                Screen.ABOUT -> AboutScreen(pad, status)
                Screen.MODEL_INFO -> ModelInfoScreen(pad)
            }
        }
        if (prog.visible) ProgressDialog(prog)
        if (confirmExit) {
            val busy = status.rec != null || status.activities.isNotEmpty()
            AlertDialog(
                onDismissRequest = { confirmExit = false },
                title = { Text("Exit Local Voice?") },
                text = { Text(
                    (if (busy) "Work is in progress. Recording stops and the audio so far is saved; unfinished transcription " +
                        "or summaries stop now (pending summaries run the next time you open the app).\n\n" else "") +
                    "All screens close, the Whisper and Gemma models are unloaded from memory and the app is shut down.") },
                confirmButton = { Button(onClick = { confirmExit = false; exiting = true; exitScope.launch { exitApp() } },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError)) { Text("Exit app") } },
                dismissButton = { TextButton(onClick = { confirmExit = false }) { Text("Cancel") } },
            )
        }
        if (exiting) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f)),
            contentAlignment = Alignment.Center) {
            Card { Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator()
                Text("Saving and closing…")
            } }
        }
    }

    /**
     * Exit app: finish the recording file cleanly, stop all background work, unload models and end the process.
     * Native model memory (Whisper/Gemma) is released when the process ends.
     */
    private suspend fun exitApp() {
        AppLog.i(this, "App", "Exit requested by user")
        // 1. Stop capture first so the WAV file header is written and the recording row is closed.
        if (AppStatus.state.value.rec?.stage == RecStage.RECORDING) {
            RecordingService.stop(this)
            withTimeoutOrNull(5000) { AppStatus.state.first { it.rec?.stage != RecStage.RECORDING } }
        }
        // 2. No watchdog alerts or background summary jobs after exit.
        getSharedPreferences("rec", MODE_PRIVATE).edit().putBoolean("want", false).commit()
        WatchdogReceiver.cancel(this)
        WorkManager.getInstance(this).cancelAllWorkByTag(SummaryWorker.TAG_ONESHOT)
        stopService(Intent(this, RecordingService::class.java))
        AppLog.i(this, "App", "Exited: models unloaded, process ending")
        delay(300)
        // 3. Close the task and end the process — frees all memory, threads and loaded models.
        finishAndRemoveTask()
        android.os.Process.killProcess(android.os.Process.myPid())
    }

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
        val reports by dao.daySummaries().collectAsState(emptyList())
        val modelsRev by ModelImports.revision.collectAsState()
        val whisperOk = remember(modelsRev) { ModelStore.hasWhisper(ctx) }
        val gemmaOk = remember(modelsRev) { ModelStore.hasGemma(ctx) }
        var nameAfterStop by remember { mutableStateOf<Pair<Long, String>?>(null) }
        val scope = rememberCoroutineScope()

        val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (it[Manifest.permission.RECORD_AUDIO] == true) RecordingService.start(ctx)
        }
        var pendingImport by remember { mutableStateOf<PendingImport?>(null) }
        val pickTest = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? ->
            if (u != null) scope.launch(Dispatchers.IO) {
                val (name, size) = runCatching {
                    ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                        if (it.moveToFirst()) (it.getString(0) ?: "audio") to (if (it.isNull(1)) null else it.getLong(1)) else null }
                }.getOrNull() ?: ((u.lastPathSegment?.substringAfterLast('/') ?: "audio") to null)
                val dur = com.localvoice.audio.AudioDecoder.durationMs(ctx, u)
                withContext(Dispatchers.Main) { pendingImport = PendingImport(u, name, dur, size) }
            }
        }
        pendingImport?.let { p ->
            AlertDialog(
                onDismissRequest = { pendingImport = null },
                icon = { Icon(painterResource(R.drawable.ic_audio_file), contentDescription = null) },
                title = { Text("Import audio file?") },
                text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(p.name) }
                        append(if (p.durationMs != null) " is ${humanDuration(p.durationMs)} long." else " — length unknown.")
                        append(" Would you like to continue?")
                    })
                    p.sizeBytes?.let { Text("Size: ${"%.1f".format(it / 1_048_576.0)} MB", style = MaterialTheme.typography.bodySmall) }
                    Text(if (gemmaOk) "It will be transcribed with Whisper, then summarized with Gemma." else
                        "It will be transcribed with Whisper (no Gemma model imported, so no summary).",
                        style = MaterialTheme.typography.bodySmall)
                } },
                confirmButton = { Button(onClick = {
                    pendingImport = null
                    Jobs.scope.launch { runCatching { FileTranscriber.run(ctx, p.uri, p.name, gemmaOk) } }
                }) { Text("Continue") } },
                dismissButton = { TextButton(onClick = { pendingImport = null }) { Text("Cancel") } },
            )
        }

        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { ModelsPanel(status) }
            item { RecordCard(status.rec, now, whisperOk,
                onStart = { perms.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)) },
                onStop = {
                    // Stop capturing immediately; naming happens afterwards so no extra audio is recorded.
                    val r = status.rec
                    RecordingService.stop(ctx)
                    if (r != null) nameAfterStop = r.clipId to r.name
                }) }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(enabled = whisperOk, onClick = { pickTest.launch(arrayOf("audio/*", "video/*")) }) {
                        Icon(painterResource(R.drawable.ic_audio_file), contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp)); Text("Import audio file") }
                }
            }
            item { Text("Recordings", style = MaterialTheme.typography.titleMedium) }
            // Recordings and daily-summary reports in one list, newest first.
            val entries = (clips.map { it.startMs to (it as Any) } + reports.map { it.createdMs to (it as Any) }).sortedByDescending { it.first }
            if (entries.isEmpty()) item { Text("No recordings yet.", style = MaterialTheme.typography.bodySmall) }
            items(entries, key = { (_, e) -> if (e is Clip) "clip-${e.id}" else "report-${(e as DaySummary).day}" }) { (_, e) ->
                if (e is Clip) ClipCard(e, dao, status.rec, prog) else ReportCard(e as DaySummary, dao)
            }
        }

        nameAfterStop?.let { (clipId, defaultName) ->
            var name by remember(clipId) { mutableStateOf(defaultName) }
            AlertDialog(
                onDismissRequest = { nameAfterStop = null },
                title = { Text("Recording stopped") },
                text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Name this recording. The last chunk and the Gemma summary are processed in the background.",
                        style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Recording name") })
                } },
                confirmButton = { Button(onClick = {
                    nameAfterStop = null
                    val n = name.trim().ifEmpty { defaultName }
                    if (n != defaultName) {
                        AppStatus.rec { r -> if (r?.clipId == clipId) r.copy(name = n) else r }
                        scope.launch(Dispatchers.IO) { dao.rename(clipId, n); AppLog.i(ctx, "Recordings", "Renamed $defaultName → $n") }
                    }
                }) { Text("Save name") } },
                dismissButton = { TextButton(onClick = { nameAfterStop = null }) { Text("Keep $defaultName") } },
            )
        }
    }

    // ---------------------------------------------------------------- Recording card + phase indicator

    @Composable
    private fun RecordCard(rec: Rec?, now: Long, whisperOk: Boolean, onStart: () -> Unit, onStop: () -> Unit) {
        if (rec == null) {
            Button(onClick = onStart, enabled = whisperOk, modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(16.dp), colors = recButtonColors()) {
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
                val pausedSet by Processing.paused.collectAsState()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Chunks: ${rec.chunksDone}/${rec.chunksSent} transcribed", style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.weight(1f))
                    if (rec.stage in setOf(RecStage.RECORDING, RecStage.FINALIZING, RecStage.SUMMARIZING))
                        PauseToggle(rec.clipId, rec.clipId in pausedSet)
                }
                if (rec.stage == RecStage.RECORDING)
                    Button(onClick = onStop, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp),
                        colors = recButtonColors()) {
                        Box(Modifier.size(14.dp).background(Color.White, RoundedCornerShape(3.dp)))
                        Spacer(Modifier.width(10.dp))
                        Text("Stop recording", fontWeight = FontWeight.SemiBold)
                    }
            }
        }
    }

    /**
     * Stop/Resume processing for one recording (live audio keeps recording while paused).
     * While paused, "Cancel processing" stops all work and deletes the recording (after confirmation).
     */
    @Composable
    private fun PauseToggle(clipId: Long, paused: Boolean) {
        var confirmCancel by remember { mutableStateOf(false) }
        val pad = PaddingValues(horizontal = 14.dp, vertical = 4.dp)
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (paused) {
                Button(onClick = { Processing.toggle(clipId) }, contentPadding = pad) { Text("▶  Resume processing") }
                OutlinedButton(onClick = { confirmCancel = true }, contentPadding = pad,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.error)) { Text("✕  Cancel processing") }
            } else OutlinedButton(onClick = { Processing.toggle(clipId) }, contentPadding = pad) { Text("⏸  Stop processing") }
        }
        if (confirmCancel) AlertDialog(
            onDismissRequest = { confirmCancel = false },
            title = { Text("Cancel processing?") },
            text = { Text("All processing stops and this recording is deleted — audio, transcript and summary. " +
                "If it is still recording, recording stops too. This cannot be undone.") },
            confirmButton = { Button(onClick = { confirmCancel = false; Processing.cancel(clipId) },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError)) { Text("Cancel & delete") } },
            dismissButton = { TextButton(onClick = { confirmCancel = false }) { Text("Keep it") } },
        )
    }

    /** Red record/stop buttons: always white text/icon, readable in light and dark themes. */
    @Composable
    private fun recButtonColors() = ButtonDefaults.buttonColors(
        containerColor = RecRed, contentColor = Color.White,
        disabledContainerColor = RecRed.copy(alpha = 0.35f), disabledContentColor = Color.White.copy(alpha = 0.8f),
    )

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
    private fun ClipCard(c: Clip, dao: VoiceDao, live: Rec?, prog: ProgressUi) {
        var open by rememberSaveable(c.id) { mutableStateOf(false) }
        var showTranscript by rememberSaveable(c.id) { mutableStateOf(false) }
        var showRun by rememberSaveable(c.id) { mutableStateOf(false) }
        var rename by remember { mutableStateOf(false) }
        var confirmDelete by remember { mutableStateOf(false) }
        val count by dao.segmentCount(c.id).collectAsState(0)
        val scope = rememberCoroutineScope()
        val fmt = remember { SimpleDateFormat("EEE d MMM HH:mm", Locale.getDefault()) }
        val tfmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
        val importing = prog.running && prog.clipId == c.id
        val isLive = (live?.clipId == c.id && live.stage != RecStage.DONE) || importing
        val pausedSet by Processing.paused.collectAsState()
        val paused = c.id in pausedSet
        val processing = importing || (live?.clipId == c.id && live.stage in setOf(RecStage.RECORDING, RecStage.FINALIZING, RecStage.SUMMARIZING))
        val state = when {
            paused && processing -> "⏸ processing paused"
            importing -> prog.stages.getOrNull(prog.currentIndex)?.let { st ->
                "importing · ${st.label.substringAfter(". ").substringBefore(" (")}" +
                    (st.fraction?.let { " ${(it * 100).toInt()}%" } ?: "") } ?: "importing…"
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
            if (processing) PauseToggle(c.id, paused)
            if (open) Column(Modifier.padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                HorizontalDivider()
                CopyHeader("Summary", c.summary?.takeIf { it != "(no speech)" }, "${ClipNames.nameOf(c)} summary")
                when (val sum = c.summary) {
                    null -> Text("No summary yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> MarkdownText(sum)
                }
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow {
                    TextButton(onClick = { showTranscript = !showTranscript }) { Text(if (showTranscript) "Hide transcript" else "Transcript") }
                    TextButton(onClick = { showRun = !showRun }) { Text(if (showRun) "Hide run details" else "Run details") }
                    TextButton(onClick = { rename = true }) { Text("Rename") }
                    TextButton(enabled = !isLive, onClick = { confirmDelete = true },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Delete") }
                }
                if (showRun) RunDetails(remember(c.stats) { RunStats.parse(c.stats) })
                if (showTranscript) {
                    val segs by dao.segmentsFlow(c.id).collectAsState(emptyList())
                    val transcript = segs.joinToString("\n") { "[${ClipNames.stamp(c, it.absStartMs, tfmt)}] ${it.text}" }
                    HorizontalDivider()
                    CopyHeader("Transcript", transcript, "${ClipNames.nameOf(c)} transcript")
                    Text(if (segs.isEmpty()) "No transcript yet." else transcript, style = MaterialTheme.typography.bodySmall)
                }
            }
          }
        }
        if (confirmDelete) AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete recording?") },
            text = { Text("\"${ClipNames.nameOf(c)}\" — its audio file, transcript and summary are permanently deleted. This cannot be undone.") },
            confirmButton = { Button(colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError), onClick = {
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
        val reports by dao.daySummaries().collectAsState(emptyList())
        val st by DayReports.state.collectAsState()
        val fmt = remember { SimpleDateFormat("EEE d MMM yyyy, HH:mm", Locale.getDefault()) }
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(enabled = ModelStore.hasGemma(this@MainActivity) && !st.running, modifier = Modifier.fillMaxWidth(),
                        onClick = { Jobs.scope.launch { DayReports.generate(applicationContext) } }) {
                        Text(if (st.running) "Generating…" else "Generate daily summary now")
                    }
                    Text("Each run creates a new report named \"daily-summary-DDMMYY-HH:MM\" from today's recording summaries. It also appears in the recordings list.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (st.message.isNotEmpty()) item {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor =
                    if (st.error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(st.message, style = MaterialTheme.typography.bodyMedium)
                        if (st.running) LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            }
            if (reports.isEmpty() && !st.running) item { Text("No daily summaries yet.", style = MaterialTheme.typography.bodyMedium) }
            itemsIndexed(reports, key = { _, d -> d.day }) { i, d -> ReportCard(d, dao, initiallyOpen = i == 0) }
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
    private fun AboutScreen(pad: PaddingValues, s: StatusState) {
        val changelog = remember { runCatching { assets.open("CHANGELOG.md").bufferedReader().readText() }
            .getOrDefault("Changelog not available.") }
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Local Voice v${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleLarge)
                    Text("Build ${BuildConfig.VERSION_CODE} · ${BuildConfig.BUILD_TYPE}", style = MaterialTheme.typography.bodySmall)
                    Text("In use — Whisper: ${s.whisperModel} · Gemma: ${s.gemmaModel}", style = MaterialTheme.typography.bodySmall)
                    Text("All processing on-device. The app has no INTERNET permission; model links open in your browser.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } }
            }
            item {
                Text("Manage models in the Models card on the Home screen; recommended downloads for this phone are under ⋮ → Models.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item { Text("Changelog", style = MaterialTheme.typography.titleMedium) }
            item { Card(Modifier.fillMaxWidth()) { MarkdownText(changelog.substringAfter("\n## ", changelog).let { "## $it" },
                Modifier.padding(14.dp)) } }
        }
    }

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
