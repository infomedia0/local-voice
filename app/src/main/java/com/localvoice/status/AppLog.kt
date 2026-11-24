package com.localvoice.status

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

/** Small persistent log (files/logs/app.log) viewable from the app's menu. */
object AppLog {
    private const val MAX_BYTES = 1_000_000L
    private val fmt = SimpleDateFormat("ddMMyy HH:mm:ss", Locale.US)
    private fun file(c: Context) = File(c.filesDir, "logs").apply { mkdirs() }.let { File(it, "app.log") }

    fun i(c: Context, tag: String, msg: String) = write(c, "I", tag, msg, null)
    fun e(c: Context, tag: String, msg: String, t: Throwable? = null) = write(c, "E", tag, msg, t)

    @Synchronized private fun write(c: Context, lvl: String, tag: String, msg: String, t: Throwable?) {
        if (lvl == "E") Log.e("LocalVoice/$tag", msg, t) else Log.i("LocalVoice/$tag", msg)
        runCatching {
            val f = file(c)
            if (f.length() > MAX_BYTES) { val keep = f.readLines().takeLast(2000); f.writeText(keep.joinToString("\n", postfix = "\n")) }
            val extra = t?.let { "\n    " + Log.getStackTraceString(it).trim().lines().take(12).joinToString("\n    ") } ?: ""
            f.appendText("${fmt.format(Date())} $lvl/$tag: $msg$extra\n")
        }
    }

    fun read(c: Context, lines: Int = 500): List<String> = runCatching { file(c).readLines().takeLast(lines) }.getOrDefault(emptyList())
    @Synchronized fun clear(c: Context) { file(c).delete() }
}
