package com.localvoice.data

import java.text.SimpleDateFormat
import java.util.*

/** Recording naming scheme: DDMMYY-HH:MM:SS (24 h). Files drop the colons, which shared storage rejects. */
object ClipNames {
    fun display(ms: Long): String = SimpleDateFormat("ddMMyy-HH:mm:ss", Locale.US).format(Date(ms))
    fun fileName(ms: Long): String = SimpleDateFormat("ddMMyy-HHmmss", Locale.US).format(Date(ms)) + ".wav"
    fun nameOf(c: Clip): String = c.name.ifBlank { display(c.startMs) }
    fun isImport(c: Clip) = c.path.startsWith("import:")

    /** Position inside a recording: 00:05, 12:30, 1:02:03. */
    fun offset(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0)
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60) }

    /** Imported files are stamped from 00:00; live recordings keep the time of day. */
    fun stamp(c: Clip, absMs: Long, timeOfDay: SimpleDateFormat): String =
        if (isImport(c)) offset(absMs - c.startMs) else timeOfDay.format(Date(absMs))
}
