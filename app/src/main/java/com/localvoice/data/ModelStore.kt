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

    fun import(c: Context, uri: Uri, dest: File) {
        val tmp = File(dest.path + ".part")
        c.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { o -> i.copyTo(o, 1 shl 20) } }
        tmp.renameTo(dest)
        val name = runCatching {
            c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() ?: dest.name
        prefs(c).edit().putString(if (dest == whisperFile(c)) "whisper" else "gemma", name).apply()
    }
}
