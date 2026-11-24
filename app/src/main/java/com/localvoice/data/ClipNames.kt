package com.localvoice.data

import java.text.SimpleDateFormat
import java.util.*

/** Recording naming scheme: DDMMYY-HH:MM:SS (24 h). Files drop the colons, which shared storage rejects. */
object ClipNames {
    fun display(ms: Long): String = SimpleDateFormat("ddMMyy-HH:mm:ss", Locale.US).format(Date(ms))
    fun fileName(ms: Long): String = SimpleDateFormat("ddMMyy-HHmmss", Locale.US).format(Date(ms)) + ".wav"
    fun nameOf(c: Clip): String = c.name.ifBlank { display(c.startMs) }
}
