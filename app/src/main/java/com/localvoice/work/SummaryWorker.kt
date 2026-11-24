package com.localvoice.work

import android.content.Context
import androidx.work.*
import com.localvoice.data.*
import com.localvoice.ml.GemmaSummarizer
import com.localvoice.ml.SummaryPrompts
import com.localvoice.status.AppLog
import java.text.SimpleDateFormat
import java.util.*

/** Summarizes finished clips; with KEY_DAY=true also builds the day summary from clip summaries. */
class SummaryWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        if (!ModelStore.hasGemma(applicationContext)) return Result.success()
        val dao = AppDb.get(applicationContext).dao()
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        GemmaSummarizer.session(applicationContext) { g ->
            for (clip in dao.unsummarized()) {
              try {
                val segs = dao.segments(clip.id)
                val text = if (segs.isEmpty()) "" else segs.joinToString("\n") { "[${fmt.format(Date(it.absStartMs))}] ${it.text}" }
                val s = if (text.isBlank()) "(no speech)" else g.summarize(text, SummaryPrompts.CLIP, ClipNames.nameOf(clip), pauseKey = clip.id)
                dao.setSummary(clip.id, s)
                if (text.isNotBlank()) dao.setStats(clip.id, (RunStats.parse(clip.stats) ?: RunStats())
                    .withGemma(g.lastRun, ModelStore.gemmaName(applicationContext), "done").toJson())
              } catch (c: com.localvoice.status.ProcessingCancelled) {
                Recordings.delete(applicationContext, clip.id, "processing cancelled")
                com.localvoice.status.Processing.clear(clip.id)
              }
            }
            if (inputData.getBoolean(KEY_DAY, false)) {
                val cal = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0) }
                val from = cal.timeInMillis
                val clips = dao.clipsBetween(from, from + 86_400_000L).filter { it.summary != null && it.summary != "(no speech)" }
                if (clips.isNotEmpty()) {
                    val body = clips.joinToString("\n\n") { "${fmt.format(Date(it.startMs))} ${ClipNames.nameOf(it)}:\n${it.summary}" }
                    val dayKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(from))
                    val day = g.summarize(body, SummaryPrompts.DAY, "day $dayKey")
                    dao.upsert(DaySummary(dayKey, day, System.currentTimeMillis()))
                    AppLog.i(applicationContext, "DaySummary", "Day summary saved for $dayKey from ${clips.size} recordings")
                }
            }
        }
        // Retention: delete clips older than N days (default 14).
        val days = applicationContext.getSharedPreferences("rec", Context.MODE_PRIVATE).getInt("retainDays", 14)
        val cutoff = System.currentTimeMillis() - days * 86_400_000L
        dao.oldClips(cutoff).forEach { java.io.File(it.path).delete() }
        dao.deleteOldSegments(cutoff); dao.deleteOldClips(cutoff)
        return Result.success()
    }
    companion object { const val KEY_DAY = "day" }
}
