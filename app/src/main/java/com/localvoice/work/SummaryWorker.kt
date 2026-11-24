package com.localvoice.work

import android.content.Context
import androidx.work.*
import com.localvoice.data.*
import com.localvoice.ml.GemmaSummarizer
import com.localvoice.status.AppLog

/** Background job: summarizes pending recordings (e.g. after a crash or Exit app). Daily reports are manual. */
class SummaryWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        if (!ModelStore.hasGemma(applicationContext)) return Result.success()
        val dao = AppDb.get(applicationContext).dao()
        try {
            if (inputData.getBoolean(KEY_DAY, false)) DayReports.generate(applicationContext)  // new "daily summary-…" report
            else GemmaSummarizer.session(applicationContext) { g -> DayReports.summarizePending(applicationContext, g, dao) }
        } catch (t: Throwable) {
            AppLog.e(applicationContext, "SummaryWorker", "Summary job failed", t)
        }
        // Retention: delete clips older than N days (default 14).
        val days = applicationContext.getSharedPreferences("rec", Context.MODE_PRIVATE).getInt("retainDays", 14)
        val cutoff = System.currentTimeMillis() - days * 86_400_000L
        dao.oldClips(cutoff).forEach { java.io.File(it.path).delete() }
        dao.deleteOldSegments(cutoff); dao.deleteOldClips(cutoff)
        return Result.success()
    }
    companion object {
        const val KEY_DAY = "day"
        /** Tag for background summary jobs (cancelled on Exit app). */
        const val TAG_ONESHOT = "oneshot"
    }
}
