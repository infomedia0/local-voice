package com.localvoice.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

/** Imports user-supplied model files into app-private storage (no network involved). */
object ModelStore {
    private fun dir(c: Context) = File(c.filesDir, "models").apply { mkdirs() }
    private fun prefs(c: Context) = c.getSharedPreferences("models", Context.MODE_PRIVATE)
    fun whisperFile(c: Context) = File(dir(c), "whisper.bin")
    fun gemmaFile(c: Context) = File(dir(c), "gemma.litertlm")
    fun hasWhisper(c: Context) = whisperFile(c).length() > 0
    fun hasGemma(c: Context) = gemmaFile(c).length() > 0

    /** Original file name the user picked, shown in the UI (e.g. ggml-small.en-q8_0.bin). */
    fun whisperName(c: Context) = prefs(c).getString("whisper", null) ?: if (hasWhisper(c)) "whisper.bin" else "not imported"
    fun gemmaName(c: Context) = prefs(c).getString("gemma", null) ?: if (hasGemma(c)) "gemma.litertlm" else "not imported"

    /** Display name and size of a picked file. */
    fun describe(c: Context, uri: Uri): Pair<String?, Long?> = runCatching {
        c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) to (if (it.isNull(1)) null else it.getLong(1)) else null
        }
    }.getOrNull() ?: (null to null)

    /** Copies the picked file into app storage, reporting (copied, total) bytes. */
    fun import(c: Context, uri: Uri, dest: File, onProgress: (Long, Long?) -> Unit = { _, _ -> }) {
        val (display, total) = describe(c, uri)
        val tmp = File(dest.path + ".part")
        c.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { o ->
            val buf = ByteArray(1 shl 20); var copied = 0L; var last = 0L
            while (true) {
                val n = i.read(buf); if (n < 0) break
                o.write(buf, 0, n); copied += n
                if (copied - last >= 8L shl 20) { last = copied; onProgress(copied, total) }
            }
            onProgress(copied, total)
        } }
        if (!tmp.renameTo(dest)) { dest.delete(); check(tmp.renameTo(dest)) { "Could not save model file" } }
        val name = display ?: dest.name
        prefs(c).edit().putString(if (dest == whisperFile(c)) "whisper" else "gemma", name).apply()
    }
}
