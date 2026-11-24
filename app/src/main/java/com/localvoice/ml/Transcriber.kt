package com.localvoice.ml

import android.content.Context
import android.os.SystemClock
import com.localvoice.audio.Vad
import com.localvoice.data.*
import com.localvoice.status.*
import com.localvoice.whisper.WhisperContext
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** offsetMs = position of pcm[0] in the recording; the first overlapMs repeat the end of the previous chunk. */
class Chunk(val clipId: Long, val clipStartMs: Long, val offsetMs: Long, val pcm: FloatArray, val index: Int, val overlapMs: Long = 0)

/**
 * Live transcription: one dedicated thread consumes 30 s chunks in order -> Whisper -> Room.
 * The recorder never blocks on this. [finish] drains the queue BEFORE freeing the native
 * context, so the native model is never freed while a chunk is mid-transcription.
 */
class Transcriber(private val ctx: Context) {
    private val exec = Executors.newSingleThreadExecutor { r -> Thread(r, "whisper-live") }
    private val scope = CoroutineScope(SupervisorJob() + exec.asCoroutineDispatcher())
    private val queue = Channel<Chunk>(Channel.UNLIMITED)
    private val dao = AppDb.get(ctx).dao()
    private val pending = AtomicInteger(0)
    private val model = ModelStore.whisperName(ctx)
    private var whisper: WhisperContext? = null
    private val context = TranscriptContext()
    private var lastTookMs = 0L
    // Run metrics
    private var loadMs = 0L; private var computeMs = 0L; private var audioMs = 0L
    private var chunks = 0; private var speechChunks = 0; private var lines = 0
    private val startedMs = System.currentTimeMillis()
    private var sessionName = ""

    private val job = scope.launch {
        for (c in queue) {
            try { if (!Processing.isCancelled(c.clipId)) process(c) } catch (_: ProcessingCancelled) {
                status("Cancelled by user", busy = false, step = "Processing cancelled")
            } catch (t: Throwable) {
                AppLog.e(ctx, TAG, "Chunk ${c.index} failed", t)
                status(t.message ?: "error", busy = false, step = "Chunk ${c.index} failed")
            } finally {
                pending.decrementAndGet()
                AppStatus.rec { it?.copy(chunksDone = maxOf(it.chunksDone, c.index), whisperBusy = false) }
            }
        }
    }

    fun submit(c: Chunk) {
        pending.incrementAndGet()
        AppStatus.rec { it?.copy(chunksSent = c.index) }
        if (queue.trySend(c).isFailure) pending.decrementAndGet()
    }

    private suspend fun process(c: Chunk) {
        sessionName = AppStatus.state.value.rec?.name ?: sessionName
        Processing.await(c.clipId) {
            status("Recording continues; chunks queue up until resumed · ${pending.get() - 1} waiting", busy = false,
                step = "Paused by user (next: chunk ${c.index})")
            AppStatus.rec { it?.copy(whisperBusy = false) }
        }
        val span = "${mmss(c.offsetMs)}–${mmss(c.offsetMs + c.pcm.size * 1000L / 16000)}"
        chunks++; audioMs += c.pcm.size * 1000L / 16000 - c.overlapMs
        if (!Vad.hasSpeech(c.pcm)) { status("No speech detected · ${pending.get() - 1} waiting", busy = false, step = "Chunk ${c.index} ($span) skipped"); return }
        val w = whisper ?: run {
            status("Reading model file", busy = true, step = "Loading Whisper model", stepStarted = System.currentTimeMillis())
            val t = SystemClock.elapsedRealtime()
            WhisperContext.create(ModelStore.whisperFile(ctx).path).also {
                whisper = it; AppStatus.whisperRef(+1); loadMs += SystemClock.elapsedRealtime() - t }
        }
        AppStatus.rec { it?.copy(whisperBusy = true) }
        status("Audio $span · ${pending.get() - 1} chunk(s) waiting", busy = true, step = "Transcribing chunk ${c.index}",
            stepStarted = System.currentTimeMillis(), expected = lastTookMs)
        val t0 = SystemClock.elapsedRealtime()
        val segs = context.accept(w.transcribe(c.pcm, prompt = context.prompt()), c.overlapMs)
        val took = SystemClock.elapsedRealtime() - t0
        var added = 0
        for (s in segs) {
            if (s.text.isBlank() || s.text.startsWith("[")) continue
            dao.insert(Segment(clipId = c.clipId, absStartMs = c.clipStartMs + c.offsetMs + s.startMs, text = s.text)); added++
        }
        lastTookMs = took
        computeMs += took; speechChunks++; lines += added
        val rtf = took / (c.pcm.size / 16.0)
        status("${"%.1f".format(took / 1000.0)}s for 30s audio · RTF ${"%.2f".format(rtf)} · +$added lines · ${pending.get() - 1} waiting",
            busy = false, step = "Chunk ${c.index} done · waiting for next")
    }

    private fun status(detail: String, busy: Boolean, step: String = "", stepStarted: Long = 0L, expected: Long = 0L) =
        AppStatus.put(KEY, Activity(title = sessionName.ifEmpty { "Live session" }, task = "Live transcription · Whisper",
            step = step, detail = detail, busy = busy, model = model, stepStartedMs = stepStarted,
            jobStartedMs = startedMs, expectedMs = expected))

    /** Transcription metrics so far (complete after [finish]). */
    fun stats() = RunStats(source = "live", audioMs = audioMs, whisperModel = model, whisperThreads = WhisperContext.DEFAULT_THREADS,
        whisperLoadMs = loadMs, transcribeMs = computeMs, chunks = chunks, speechChunks = speechChunks, lines = lines)

    /** Number of chunks still waiting or in progress. */
    fun remaining() = pending.get()

    /** Stop accepting chunks, wait for the queue to drain, then free the native model. */
    suspend fun finish() {
        queue.close()
        job.join()
        whisper?.close()?.also { AppStatus.whisperRef(-1) }
        whisper = null
        scope.cancel(); exec.shutdown()
        AppStatus.remove(KEY)
    }

    companion object {
        private const val TAG = "Transcriber"
        private const val KEY = "whisper-live"
        fun mmss(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }
    }
}
