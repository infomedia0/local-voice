package com.localvoice.ml

import android.content.Context
import android.net.Uri
import com.localvoice.audio.AudioDecoder
import com.localvoice.data.*
import com.localvoice.status.*
import com.localvoice.whisper.WhisperContext
import kotlinx.coroutines.runBlocking
import java.text.SimpleDateFormat
import java.util.*

/** Test path: transcribe a user-picked audio file as a normal clip, then summarize with Gemma. Reports to [Progress]. */
object FileTranscriber {
    private const val LOAD = 0; private const val TRANSCRIBE = 1; private const val SUMMARIZE = 2

    fun run(ctx: Context, uri: Uri, name: String, summarize: Boolean) {
        Progress.start("Device Media Upload · $name", "1. Loading Whisper model", "2. Transcribing audio (Whisper)", "3. Summarizing (Gemma)")
        try { runInner(ctx, uri, name, summarize) } catch (c: ProcessingCancelled) {
            AppLog.i(ctx, "MediaUpload", "$name: processing cancelled by user")
            runCatching { runBlocking { Recordings.delete(ctx, c.clipId, "processing cancelled") } }
            Processing.clear(c.clipId)
            Progress.clear()
        } catch (t: Throwable) {
            AppLog.e(ctx, "MediaUpload", "Media upload $name failed", t)
            Progress.ui.value.clipId?.let { id ->
                runCatching { runBlocking {
                    val dao = AppDb.get(ctx).dao()
                    dao.closeClip(id, dao.lastSegmentMs(id) ?: System.currentTimeMillis())
                    dao.setSummary(id, "(import failed: ${t.message ?: t.javaClass.simpleName})")
                } }
            }
            Progress.fail(t.message ?: t.javaClass.simpleName); throw t
        }
    }

    private fun runInner(ctx: Context, uri: Uri, name: String, summarize: Boolean) {
        val dao = AppDb.get(ctx).dao()
        val start = System.currentTimeMillis()
        val clipId = runBlocking { dao.insert(Clip(startMs = start, path = "import:$name", name = name)) }
        Progress.setClip(clipId)
        val totalMs = AudioDecoder.durationMs(ctx, uri)
        var offset = 0L; var segCount = 0; var chunks = 0
        var stats = RunStats(source = "import", sourceFile = name, whisperModel = ModelStore.whisperName(ctx),
            whisperThreads = WhisperContext.DEFAULT_THREADS)

        Progress.running(LOAD, null, "Reading model file…")
        val tLoad = System.currentTimeMillis()
        WhisperContext.create(ModelStore.whisperFile(ctx).path).also { AppStatus.whisperRef(+1) }.use { w -> try {
            stats = stats.copy(whisperLoadMs = System.currentTimeMillis() - tLoad)
            Progress.done(LOAD, "Loaded in ${(System.currentTimeMillis() - tLoad) / 1000.0}s")
            Progress.running(TRANSCRIBE, if (totalMs != null) 0f else null, "Decoding…")
            val t0 = System.currentTimeMillis()
            val context = TranscriptContext()
            // Silence-aware ≤30 s windows with 1 s overlap; previous text is passed as Whisper's prompt.
            val chunker = Chunker { pcm, startSample, overlap ->
                Processing.awaitBlocking(clipId) { Progress.running(TRANSCRIBE, totalMs?.let { (offset.toFloat() / it).coerceIn(0f, 0.99f) },
                    "Paused by user at ${offset / 1000}s — tap Resume processing") }
                val chunkStartMs = startSample * 1000 / 16000
                val overlapMs = overlap * 1000L / 16000
                for (s in context.accept(w.transcribe(pcm, prompt = context.prompt()), overlapMs)) {
                    runBlocking { dao.insert(Segment(clipId = clipId, absStartMs = start + chunkStartMs + s.startMs, text = s.text)) }
                    segCount++
                }
                offset = chunkStartMs + pcm.size * 1000L / 16000; chunks++
                val frac = totalMs?.let { (offset.toFloat() / it).coerceIn(0f, 0.99f) }
                Progress.running(TRANSCRIBE, frac, "${offset / 1000}s${totalMs?.let { " of ${it / 1000}s" } ?: ""} · $segCount segments")
            }
            AudioDecoder.decode(ctx, uri) { block -> chunker.push(block) }
            chunker.flush()
            // (model ref released in finally below)
            stats = stats.copy(transcribeMs = System.currentTimeMillis() - t0, audioMs = offset, chunks = chunks,
                speechChunks = chunks, lines = segCount)
            AppLog.i(ctx, "MediaUpload", "$name: ${offset / 1000}s audio in ${"%.1f".format((System.currentTimeMillis() - t0) / 1000.0)}s, $segCount lines")
            Progress.done(TRANSCRIBE, "${offset / 1000}s audio in ${"%.1f".format((System.currentTimeMillis() - t0) / 1000.0)}s · $segCount segments")
        } finally { AppStatus.whisperRef(-1) } }
        runBlocking { dao.closeClip(clipId, start + offset); dao.setStats(clipId, stats.toJson()) }

        if (!summarize || !ModelStore.hasGemma(ctx)) {
            runBlocking { dao.setStats(clipId, stats.copy(summaryStatus = "skipped: Gemma not imported").toJson()) }
            Progress.skipped(SUMMARIZE, "Skipped (Gemma model not imported)"); return }
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        // Imported audio is stamped from 00:00 (position in the file), not the time of import.
        val text = runBlocking { dao.segments(clipId) }.joinToString("\n") { "[${ClipNames.offset(it.absStartMs - start)}] ${it.text}" }
        if (text.isBlank()) { runBlocking { dao.setStats(clipId, stats.copy(summaryStatus = "skipped: no speech").toJson()) }
            Progress.skipped(SUMMARIZE, "No speech detected"); runBlocking { dao.setSummary(clipId, "(no speech)") }; return }
        Progress.running(SUMMARIZE, null, "Loading Gemma model…")
        var run = GemmaRun()
        val gemmaName = ModelStore.gemmaName(ctx)
        val summary = try {
            GemmaSummarizer.session(ctx) { g ->
                try { g.summarize(text, SummaryPrompts.CLIP, name, pauseKey = clipId) { frac, detail -> Progress.running(SUMMARIZE, frac, "${g.backendName.ifEmpty { "…" }} · $detail") } }
                finally { run = g.lastRun }
            }
        } catch (t: Throwable) {
            runBlocking { dao.setStats(clipId, stats.withGemma(run, gemmaName, "failed: ${t.message}").toJson()) }; throw t
        }
        runBlocking { dao.setSummary(clipId, summary); dao.setStats(clipId, stats.withGemma(run, gemmaName, "done").toJson()) }
        Progress.done(SUMMARIZE, "Summary saved")
    }
}

