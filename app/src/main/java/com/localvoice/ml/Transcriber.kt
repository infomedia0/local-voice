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

class Chunk(val clipId: Long, val clipStartMs: Long, val offsetMs: Long, val pcm: FloatArray, val index: Int)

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

    private val job = scope.launch {
        for (c in queue) {
            try { process(c) } catch (t: Throwable) {
                AppLog.e(ctx, TAG, "Chunk ${c.index} failed", t)
                status("Chunk ${c.index} failed: ${t.message}", busy = false)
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
        val span = "${mmss(c.offsetMs)}–${mmss(c.offsetMs + c.pcm.size * 1000L / 16000)}"
        if (!Vad.hasSpeech(c.pcm)) { status("Chunk ${c.index} ($span): silence, skipped · queue ${pending.get() - 1}", busy = false); return }
        val w = whisper ?: run {
            status("Loading model…", busy = true)
            WhisperContext.create(ModelStore.whisperFile(ctx).path).also { whisper = it; AppStatus.whisperRef(+1) }
        }
        AppStatus.rec { it?.copy(whisperBusy = true) }
        status("Transcribing chunk ${c.index} ($span) · queue ${pending.get() - 1}", busy = true)
        val t0 = SystemClock.elapsedRealtime()
        val segs = w.transcribe(c.pcm)
        val took = SystemClock.elapsedRealtime() - t0
        var added = 0
        for (s in segs) {
            if (s.text.isBlank() || s.text.startsWith("[")) continue
            dao.insert(Segment(clipId = c.clipId, absStartMs = c.clipStartMs + c.offsetMs + s.startMs, text = s.text)); added++
        }
        val rtf = took / (c.pcm.size / 16.0)
        status("Chunk ${c.index} done in ${"%.1f".format(took / 1000.0)}s · RTF ${"%.2f".format(rtf)} · +$added lines · queue ${pending.get() - 1}", busy = false)
    }

    private fun status(detail: String, busy: Boolean) = AppStatus.put(KEY, Activity("Whisper · live", detail, null, busy, model))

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
