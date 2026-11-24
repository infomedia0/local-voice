package com.localvoice.work

import android.content.Context
import com.localvoice.data.*
import com.localvoice.ml.GemmaSummarizer
import com.localvoice.ml.SummaryPrompts
import com.localvoice.status.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.*

/**
 * Daily summary reports. Every run creates a NEW report named "daily-summary-DDMMYY-HH:MM"
 * (stored in the DaySummary table, keyed by that name), built from today's recording summaries.
 */
object DayReports {
    /** Last outcome, shown on the Day summaries screen ("" = nothing yet). */
    data class State(val running: Boolean = false, val message: String = "", val error: Boolean = false)
    private val _state = MutableStateFlow(State()); val state: StateFlow<State> = _state

    fun reportName(ms: Long): String = "daily-summary-" + SimpleDateFormat("ddMMyy-HH:mm", Locale.US).format(Date(ms))

    /** Summarize any recordings still missing a summary (used by the worker and before a day report). */
    fun summarizePending(c: Context, g: GemmaSummarizer, dao: VoiceDao, onEach: (Int, Int, Clip) -> Unit = { _, _, _ -> }) {
        val pending = kotlinx.coroutines.runBlocking { dao.unsummarized() }
        pending.forEachIndexed { i, clip ->
            onEach(i + 1, pending.size, clip)
            try {
                val segs = kotlinx.coroutines.runBlocking { dao.segments(clip.id) }
                val text = segs.joinToString("\n") { "[${ClipNames.stamp(clip, it.absStartMs, SimpleDateFormat("HH:mm:ss", Locale.getDefault()))}] ${it.text}" }
                val s = if (text.isBlank()) "(no speech)" else g.summarize(text, SummaryPrompts.CLIP, ClipNames.nameOf(clip), pauseKey = clip.id)
                kotlinx.coroutines.runBlocking {
                    dao.setSummary(clip.id, s)
                    if (text.isNotBlank()) dao.setStats(clip.id, (RunStats.parse(clip.stats) ?: RunStats())
                        .withGemma(g.lastRun, ModelStore.gemmaName(c), "done").toJson())
                }
            } catch (x: ProcessingCancelled) {
                kotlinx.coroutines.runBlocking { Recordings.delete(c, clip.id, "processing cancelled") }
                Processing.clear(clip.id)
            }
        }
    }

    /** Builds a new daily report from today's recordings. Safe to call from a worker or an in-app job. */
    suspend fun generate(c: Context): Boolean {
        if (_state.value.running) return false
        val now = System.currentTimeMillis()
        val name = reportName(now)
        fun status(msg: String, err: Boolean = false, running: Boolean = true) { _state.value = State(running, msg, err) }
        fun task(step: String, p: Float? = null) = AppStatus.put("day", Activity(title = name, task = "Daily summary", step = step,
            progress = p, busy = true, jobStartedMs = now, stepStartedMs = System.currentTimeMillis()))
        if (!ModelStore.hasGemma(c)) { status("Import a Gemma model first — the daily summary is written by Gemma.", true, false); return false }
        val dao = AppDb.get(c).dao()
        status("Preparing $name…"); task("Collecting today's recordings")
        return try {
            val from = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            var saved = false
            GemmaSummarizer.session(c) { g ->
                summarizePending(c, g, dao) { i, n, clip ->
                    status("Summarizing recording $i of $n first: ${ClipNames.nameOf(clip)}"); task("Summarizing pending recording $i/$n")
                }
                val clips = kotlinx.coroutines.runBlocking { dao.clipsBetween(from, now) }
                    .filter { it.summary != null && !it.summary.startsWith("(") }
                if (clips.isEmpty()) {
                    status("No recordings with a summary today yet — record or import something first.", true, false)
                    AppLog.i(c, "DaySummary", "$name skipped: no summarized recordings today")
                } else {
                    val tf = SimpleDateFormat("HH:mm", Locale.getDefault())
                    val body = clips.joinToString("\n\n") { "${tf.format(Date(it.startMs))} ${ClipNames.nameOf(it)}:\n${it.summary}" }
                    status("Writing $name from ${clips.size} recording${if (clips.size == 1) "" else "s"}…")
                    val text = g.summarize(body, SummaryPrompts.DAY, name)
                    kotlinx.coroutines.runBlocking { dao.upsert(DaySummary(name, text, System.currentTimeMillis())) }
                    AppLog.i(c, "DaySummary", "Saved $name from ${clips.size} recordings")
                    status("Saved $name (${clips.size} recording${if (clips.size == 1) "" else "s"}).", false, false)
                    saved = true
                }
            }
            saved
        } catch (t: Throwable) {
            AppLog.e(c, "DaySummary", "$name failed", t)
            status("Daily summary failed: ${t.message ?: t.javaClass.simpleName}", true, false)
            false
        } finally {
            AppStatus.remove("day")
            if (_state.value.running) _state.value = _state.value.copy(running = false)
        }
    }
}
