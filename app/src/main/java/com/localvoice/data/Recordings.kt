package com.localvoice.data

import android.content.Context
import com.localvoice.status.AppLog
import java.io.File

object Recordings {
    /** Permanently removes a recording: its audio file (live recordings only), transcript and summary. */
    suspend fun delete(c: Context, clipId: Long, reason: String) {
        val dao = AppDb.get(c).dao()
        val clip = dao.clip(clipId) ?: return
        if (!ClipNames.isImport(clip)) File(clip.path).delete()
        dao.deleteSegments(clipId); dao.deleteClip(clipId)
        AppLog.i(c, "Recordings", "Deleted ${ClipNames.nameOf(clip)} ($reason)")
    }
}
