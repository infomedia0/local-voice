package com.localvoice.data

import org.json.JSONObject

/** Per-recording processing metrics, stored as JSON in Clip.stats. Times in ms. */
data class RunStats(
    val source: String = "live",          // "live" | "import"
    val sourceFile: String? = null,       // imported file name with extension
    val audioMs: Long = 0,
    // Transcription (Whisper)
    val whisperModel: String = "", val whisperThreads: Int = 0,
    val whisperLoadMs: Long = 0, val transcribeMs: Long = 0,
    val chunks: Int = 0, val speechChunks: Int = 0, val lines: Int = 0,
    // Summary (Gemma)
    val gemmaModel: String? = null, val gemmaBackend: String? = null, val mtp: Boolean = false,
    val gemmaLoadMs: Long = 0, val summaryMs: Long = 0, val gemmaCalls: Int = 0,
    val prefillTokens: Int = 0, val decodeTokens: Int = 0,
    val prefillTps: Double = 0.0, val decodeTps: Double = 0.0, val ttftMs: Long = 0,
    val summaryStatus: String = "",       // "done" | "skipped: …" | "failed: …"
) {
    val transcribeTotalMs get() = whisperLoadMs + transcribeMs
    val summaryTotalMs get() = gemmaLoadMs + summaryMs

    fun toJson(): String = JSONObject().apply {
        put("source", source); sourceFile?.let { put("sourceFile", it) }; put("audioMs", audioMs)
        put("whisperModel", whisperModel); put("whisperThreads", whisperThreads)
        put("whisperLoadMs", whisperLoadMs); put("transcribeMs", transcribeMs)
        put("chunks", chunks); put("speechChunks", speechChunks); put("lines", lines)
        gemmaModel?.let { put("gemmaModel", it) }; gemmaBackend?.let { put("gemmaBackend", it) }; put("mtp", mtp)
        put("gemmaLoadMs", gemmaLoadMs); put("summaryMs", summaryMs); put("gemmaCalls", gemmaCalls)
        put("prefillTokens", prefillTokens); put("decodeTokens", decodeTokens)
        put("prefillTps", prefillTps); put("decodeTps", decodeTps); put("ttftMs", ttftMs)
        put("summaryStatus", summaryStatus)
    }.toString()

    /** Copies the Gemma half of [g] into these stats. */
    fun withGemma(g: GemmaRun, model: String, status: String) = copy(
        gemmaModel = model, gemmaBackend = g.backend, mtp = g.mtp, gemmaLoadMs = g.loadMs, summaryMs = g.summaryMs,
        gemmaCalls = g.calls, prefillTokens = g.prefillTokens, decodeTokens = g.decodeTokens,
        prefillTps = g.prefillTps, decodeTps = g.decodeTps, ttftMs = g.ttftMs, summaryStatus = status,
    )

    companion object {
        fun parse(s: String?): RunStats? = s?.let { runCatching {
            val o = JSONObject(it)
            RunStats(
                o.optString("source", "live"), o.optString("sourceFile").ifEmpty { null }, o.optLong("audioMs"),
                o.optString("whisperModel"), o.optInt("whisperThreads"), o.optLong("whisperLoadMs"), o.optLong("transcribeMs"),
                o.optInt("chunks"), o.optInt("speechChunks"), o.optInt("lines"),
                o.optString("gemmaModel").ifEmpty { null }, o.optString("gemmaBackend").ifEmpty { null }, o.optBoolean("mtp"),
                o.optLong("gemmaLoadMs"), o.optLong("summaryMs"), o.optInt("gemmaCalls"),
                o.optInt("prefillTokens"), o.optInt("decodeTokens"), o.optDouble("prefillTps", 0.0), o.optDouble("decodeTps", 0.0),
                o.optLong("ttftMs"), o.optString("summaryStatus"),
            )
        }.getOrNull() }
    }
}

/** Metrics for one summarize() run, from LiteRT-LM's BenchmarkInfo. */
data class GemmaRun(
    val backend: String = "", val mtp: Boolean = true, val loadMs: Long = 0, val summaryMs: Long = 0, val calls: Int = 0,
    val prefillTokens: Int = 0, val decodeTokens: Int = 0, val prefillTps: Double = 0.0, val decodeTps: Double = 0.0, val ttftMs: Long = 0,
)
