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
        Progress.start("Progress: $name", "1. Loading Whisper model", "2. Transcribing audio (Whisper)", "3. Summarizing (Gemma)")
        try { runInner(ctx, uri, name, summarize) } catch (t: Throwable) {
            AppLog.e(ctx, "TestFile", "Test file $name failed", t); Progress.fail(t.message ?: t.javaClass.simpleName); throw t
        }
    }

    private fun runInner(ctx: Context, uri: Uri, name: String, summarize: Boolean) {
        val dao = AppDb.get(ctx).dao()
        val start = System.currentTimeMillis()
        val clipId = runBlocking { dao.insert(Clip(startMs = start, path = "import:$name", name = name)) }
        val totalMs = AudioDecoder.durationMs(ctx, uri)
        val chunkSamples = 16000 * 30
        var buf = FloatArray(chunkSamples); var n = 0; var offset = 0L; var segCount = 0

        Progress.running(LOAD, null, "Reading model file…")
        val tLoad = System.currentTimeMillis()
        WhisperContext.create(ModelStore.whisperFile(ctx).path).also { AppStatus.whisperRef(+1) }.use { w ->
            Progress.done(LOAD, "Loaded in ${(System.currentTimeMillis() - tLoad) / 1000.0}s")
            Progress.running(TRANSCRIBE, if (totalMs != null) 0f else null, "Decoding…")
            val t0 = System.currentTimeMillis()
            fun flush(len: Int) {
                val pcm = if (len == chunkSamples) buf else buf.copyOf(len)
                for (s in w.transcribe(pcm)) {
                    if (s.text.isBlank() || s.text.startsWith("[")) continue
                    runBlocking { dao.insert(Segment(clipId = clipId, absStartMs = start + offset + s.startMs, text = s.text)) }
                    segCount++
                }
                offset += len * 1000L / 16000
                val frac = totalMs?.let { (offset.toFloat() / it).coerceIn(0f, 0.99f) }
                Progress.running(TRANSCRIBE, frac, "${offset / 1000}s${totalMs?.let { " of ${it / 1000}s" } ?: ""} · $segCount segments")
            }
            AudioDecoder.decode(ctx, uri) { block ->
                var i = 0
                while (i < block.size) {
                    val take = minOf(block.size - i, chunkSamples - n)
                    System.arraycopy(block, i, buf, n, take); n += take; i += take
                    if (n == chunkSamples) { flush(n); buf = FloatArray(chunkSamples); n = 0 }
                }
            }
            if (n > 0) flush(n)
            AppStatus.whisperRef(-1)
            AppLog.i(ctx, "TestFile", "$name: ${offset / 1000}s audio in ${"%.1f".format((System.currentTimeMillis() - t0) / 1000.0)}s, $segCount lines")
            Progress.done(TRANSCRIBE, "${offset / 1000}s audio in ${"%.1f".format((System.currentTimeMillis() - t0) / 1000.0)}s · $segCount segments")
        }
        runBlocking { dao.closeClip(clipId, start + offset) }

        if (!summarize || !ModelStore.hasGemma(ctx)) { Progress.skipped(SUMMARIZE, "Skipped (Gemma model not imported)"); return }
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        val text = runBlocking { dao.segments(clipId) }.joinToString("\n") { "[${fmt.format(Date(it.absStartMs))}] ${it.text}" }
        if (text.isBlank()) { Progress.skipped(SUMMARIZE, "No speech detected"); runBlocking { dao.setSummary(clipId, "(no speech)") }; return }
        Progress.running(SUMMARIZE, null, "Loading Gemma model…")
        val summary = GemmaSummarizer.session(ctx) { g ->
            g.summarize(text, SummaryPrompts.CLIP, name) { frac, detail -> Progress.running(SUMMARIZE, frac, "${g.backendName.ifEmpty { "…" }} · $detail") }
        }
        runBlocking { dao.setSummary(clipId, summary) }
        Progress.done(SUMMARIZE, "Summary saved")
    }
}

