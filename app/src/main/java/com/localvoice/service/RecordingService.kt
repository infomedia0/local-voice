package com.localvoice.service

import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.media.*
import android.os.*
import androidx.core.app.NotificationCompat
import com.localvoice.R
import com.localvoice.audio.WavWriter
import com.localvoice.data.*
import com.localvoice.ml.*
import com.localvoice.status.*
import com.localvoice.ui.MainActivity
import kotlinx.coroutines.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * One live session = Start..Stop. Audio goes to a single WAV; every 30 s a chunk is queued for
 * Whisper. On Stop: finish the last chunk, drain transcription, summarize with Gemma, then stop.
 */
class RecordingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var wake: PowerManager.WakeLock? = null
    @Volatile private var stopRequested = false
    @Volatile private var stopName: String? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopName = intent.getStringExtra(EXTRA_NAME)
            stopRequested = true
            prefs().edit().putBoolean("want", false).apply()
            AppLog.i(this, TAG, "Stop requested (name=${stopName ?: "default"})")
            if (!running) stopSelf()
            return START_NOT_STICKY
        }
        if (intent == null) { stopSelf(); return START_NOT_STICKY } // never auto-restart a mic service from background
        try {
            startForeground(NOTIF_ID, notification("Starting…", null), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (t: Throwable) {
            AppLog.e(this, TAG, "startForeground failed", t); stopSelf(); return START_NOT_STICKY
        }
        if (running) return START_NOT_STICKY
        running = true; stopRequested = false; stopName = null
        prefs().edit().putBoolean("want", true).apply()
        wake = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "localvoice:rec").apply { acquire() }
        WatchdogReceiver.schedule(this)
        scope.launch { runSession() }
        return START_NOT_STICKY
    }

    private suspend fun runSession() {
        val dao = AppDb.get(this).dao()
        val start = System.currentTimeMillis()
        val name = ClipNames.display(start)
        val file = File(getExternalFilesDir("clips") ?: filesDir, ClipNames.fileName(start))
        var clipId = 0L
        var end = start
        var transcriber: Transcriber? = null
        try {
            clipId = dao.insert(Clip(startMs = start, path = file.path, name = name))
            AppStatus.rec { Rec(clipId, name, start) }
            AppLog.i(this, TAG, "Session $name started → ${file.name}")
            transcriber = Transcriber(this)
            notify("Recording $name", start)
            recordAudio(file, clipId, start, transcriber)
        } catch (t: Throwable) {
            AppLog.e(this, TAG, "Recording failed", t)
            AppStatus.rec { it?.copy(message = "Recording error: ${t.message}") }
        }
        end = System.currentTimeMillis()
        prefs().edit().putBoolean("want", false).apply()

        // Finalize: never lose the session, even if something above failed.
        // A name passed with Stop (if any) applies now; the UI may also rename later while we finish.
        stopName?.trim()?.takeIf { it.isNotEmpty() }?.let { n -> AppStatus.rec { it?.copy(name = n) }; if (clipId != 0L) runCatching { dao.rename(clipId, n) } }
        fun curName() = AppStatus.state.value.rec?.takeIf { it.clipId == clipId }?.name ?: name
        var stage = RecStage.DONE
        try {
            if (clipId != 0L) dao.closeClip(clipId, end)
            AppStatus.rec { it?.copy(endMs = end, stage = RecStage.FINALIZING) }
            Processing.throwIfCancelled(clipId)
            notify("Finishing transcription of ${curName()}…", null)
            transcriber?.finish()
            val segs = if (clipId != 0L) dao.segments(clipId) else emptyList()
            AppLog.i(this, TAG, "Session ${curName()}: ${Transcriber.mmss(end - start)} recorded, ${segs.size} lines transcribed")
            var stats = (transcriber?.stats() ?: RunStats()).copy(audioMs = end - start)
            when {
                clipId == 0L -> Unit
                segs.isEmpty() -> { dao.setSummary(clipId, "(no speech)"); stats = stats.copy(summaryStatus = "skipped: no speech") }
                !ModelStore.hasGemma(this) -> {
                    AppLog.i(this, TAG, "Gemma not imported; summary skipped")
                    stats = stats.copy(summaryStatus = "skipped: Gemma not imported")
                }
                else -> {
                    AppStatus.rec { it?.copy(stage = RecStage.SUMMARIZING, summaryProgress = null) }
                    notify("Summarizing ${curName()}…", null)
                    val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                    val text = segs.joinToString("\n") { "[${fmt.format(Date(it.absStartMs))}] ${it.text}" }
                    var run = GemmaRun()
                    val summary = try {
                        GemmaSummarizer.session(this) { g ->
                            try { g.summarize(text, SummaryPrompts.CLIP, curName(), pauseKey = clipId) { f, _ -> AppStatus.rec { r -> r?.copy(summaryProgress = f) } } }
                            finally { run = g.lastRun }
                        }
                    } catch (t: Throwable) {
                        dao.setStats(clipId, stats.withGemma(run, ModelStore.gemmaName(this), "failed: ${t.message}").toJson()); throw t
                    }
                    stats = stats.withGemma(run, ModelStore.gemmaName(this), "done")
                    dao.setSummary(clipId, summary)
                    AppLog.i(this, TAG, "Summary saved for ${curName()} (${summary.length} chars)")
                }
            }
            if (clipId != 0L) dao.setStats(clipId, stats.toJson())
            AppStatus.rec { it?.copy(stage = RecStage.DONE, summaryProgress = 1f) }
        } catch (t: Throwable) {
            stage = RecStage.FAILED
            if (t is ProcessingCancelled || Processing.isCancelled(clipId)) AppLog.i(this, TAG, "Processing of ${curName()} cancelled by user")
            else AppLog.e(this, TAG, "Finalizing ${curName()} failed", t)
            AppStatus.rec { it?.copy(stage = RecStage.FAILED, message = t.message ?: t.javaClass.simpleName) }
        } finally {
            running = false
            wake?.takeIf { it.isHeld }?.release()
            if (Processing.isCancelled(clipId)) {
                // User cancelled: let the transcriber drain (it skips cancelled chunks), then delete everything.
                withContext(NonCancellable) {
                    runCatching { transcriber?.finish() }
                    runCatching { Recordings.delete(this@RecordingService, clipId, "processing cancelled") }
                }
                Processing.clear(clipId)
                AppStatus.rec { r -> if (r?.clipId == clipId) null else r }
            } else AppStatus.clearRecLater(clipId, if (stage == RecStage.DONE) 4000 else 15000)
            withContext(NonCancellable + Dispatchers.Main) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun recordAudio(file: File, clipId: Long, start: Long, tr: Transcriber) {
        val rate = 16000
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, rate * 4))
        check(rec.state == AudioRecord.STATE_INITIALIZED) { "Microphone unavailable" }
        val wav = WavWriter(file)
        val block = ShortArray(rate / 10)
        var index = 0; var blocks = 0
        val fblock = FloatArray(block.size)
        val chunker = Chunker { pcm, startSample, overlap ->
            tr.submit(Chunk(clipId, start, startSample * 1000 / rate, pcm, ++index, overlap * 1000L / rate))
        }
        rec.startRecording()
        try {
            while (!stopRequested && !Processing.isCancelled(clipId)) {
                val r = rec.read(block, 0, block.size)
                if (r <= 0) { if (r < 0) AppLog.e(this, TAG, "AudioRecord.read error $r"); Thread.sleep(20); continue }
                wav.write(block, r)
                var sq = 0.0
                for (i in 0 until r) { val f = block[i] / 32768f; sq += f * f; fblock[i] = f }
                chunker.push(fblock, r)
                if (++blocks % 2 == 0) {
                    val db = 20 * log10(sqrt(sq / r).coerceAtLeast(1e-6))
                    val lvl = ((db + 60) / 60).toFloat().coerceIn(0f, 1f)
                    AppStatus.rec { it?.copy(level = lvl, nextChunkFrac = chunker.fill()) }
                }
            }
            chunker.flush() // last partial chunk
        } finally {
            runCatching { rec.stop() }; rec.release(); wav.close()
        }
    }

    override fun onDestroy() {
        // The session coroutine owns all cleanup; only cancel if the system tears us down mid-session.
        if (running) AppLog.e(this, TAG, "Service destroyed while session running")
        scope.cancel()
        wake?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    private fun prefs() = getSharedPreferences("rec", MODE_PRIVATE)

    private fun notify(text: String, chronoStart: Long?) =
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(text, chronoStart))

    private fun notification(text: String, chronoStart: Long?): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("rec", "Recording", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0, Intent(this, RecordingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, "rec").setSmallIcon(R.drawable.ic_stat_mic)
            .setContentTitle("Local Voice").setContentText(text).setOngoing(true).setContentIntent(open)
            .apply { if (chronoStart != null) { setUsesChronometer(true); setWhen(chronoStart); addAction(0, "Stop", stop) } }
            .build()
    }

    companion object {
        private const val TAG = "Recorder"
        private const val NOTIF_ID = 1
        const val ACTION_STOP = "stop"
        const val EXTRA_NAME = "name"
        @Volatile var running = false
        fun start(c: Context) = c.startForegroundService(Intent(c, RecordingService::class.java))
        fun stop(c: Context, name: String? = null) =
            c.startService(Intent(c, RecordingService::class.java).setAction(ACTION_STOP).putExtra(EXTRA_NAME, name))
    }
}
