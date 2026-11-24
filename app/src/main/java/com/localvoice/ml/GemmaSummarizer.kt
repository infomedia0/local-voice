package com.localvoice.ml

import android.content.Context
import com.google.ai.edge.litertlm.*
import com.localvoice.data.GemmaRun
import com.localvoice.data.ModelStore
import com.localvoice.status.*
import java.util.concurrent.Semaphore

/** Wraps LiteRT-LM (Gemma). Use via [GemmaSummarizer.session] so only one engine is ever loaded. */
@OptIn(ExperimentalApi::class)
class GemmaSummarizer @PublishedApi internal constructor(private val ctx: Context) : AutoCloseable {
    private var engine: Engine? = null
    /** "GPU" or "CPU" once the engine is loaded. */
    var backendName = ""; private set
    private val model = ModelStore.gemmaName(ctx)
    /** Metrics of the most recent [summarize] call. */
    var lastRun = GemmaRun(); private set
    private var loadMsPending = 0L
    // Per-run accumulators filled by ask().
    private var calls = 0; private var prefillTok = 0; private var decodeTok = 0
    private var prefillSec = 0.0; private var decodeSec = 0.0; private var ttftSum = 0.0

    private fun engine(label: String): Engine = engine ?: run {
        AppStatus.put(KEY, Activity("Gemma", "Loading model for $label…", null, true, model))
        val path = ModelStore.gemmaFile(ctx).path
        val cache = ctx.cacheDir.path
        // Multi-Token Prediction (speculative decoding): up to ~2.2x decode on GPU per Google's docs.
        val mtp = SpeculativeDecodingConfig(SpeculativeDecodingMode.ON)
        ExperimentalFlags.enableBenchmark = true // per-call prefill/decode token counts and speeds
        val t0 = System.currentTimeMillis()
        val build = { backend: Backend ->
            Engine(EngineConfig(modelPath = path, backend = backend, cacheDir = cache, speculativeDecodingConfig = mtp)).also { it.initialize() }
        }
        val e = runCatching { build(Backend.GPU()).also { backendName = "GPU" } }
            .onFailure { AppLog.e(ctx, TAG, "GPU backend failed, falling back to CPU", it) }
            .getOrNull() ?: build(Backend.CPU(Runtime.getRuntime().availableProcessors())).also { backendName = "CPU" }
        loadMsPending = System.currentTimeMillis() - t0
        AppStatus.gemmaBackend(backendName)
        AppLog.i(ctx, TAG, "Gemma loaded on $backendName ($model) in ${loadMsPending} ms")
        e.also { engine = it }
    }

    private fun ask(prompt: String): String {
        val conv = engine?.createConversation() ?: error("engine not loaded")
        return conv.use { c ->
            val out = c.sendMessage(prompt).toString()
            calls++
            runCatching { c.getBenchmarkInfo() }.getOrNull()?.let { b ->
                prefillTok += b.lastPrefillTokenCount; decodeTok += b.lastDecodeTokenCount
                if (b.lastPrefillTokensPerSecond > 0) prefillSec += b.lastPrefillTokenCount / b.lastPrefillTokensPerSecond
                if (b.lastDecodeTokensPerSecond > 0) decodeSec += b.lastDecodeTokenCount / b.lastDecodeTokensPerSecond
                ttftSum += b.timeToFirstTokenInSecond
            }
            out
        }
    }

    /**
     * Summarizes [text] within Gemma's context window. Short text = one call. Long text (e.g. 2–3 h recordings):
     *  1. split at line boundaries into ~[maxChars] parts (never mid-sentence);
     *  2. each part is summarized into notes, given the previous part's notes as context ("rolling context"),
     *     so names, topics and open threads carry forward without re-sending the whole transcript;
     *  3. the ordered notes are merged the same way until they fit, then one final summary is written.
     */
    fun summarize(text: String, instruction: String, label: String, maxChars: Int = 9000, pauseKey: Long? = null,
                  onProgress: (Float?, String) -> Unit = { _, _ -> }): String {
        val jobStart = System.currentTimeMillis()
        var stepStart = jobStart
        var lastStep = ""
        fun report(f: Float?, msg: String, step: String = msg) {
            onProgress(f, msg)
            if (step != lastStep) { stepStart = System.currentTimeMillis(); lastStep = step }
            AppStatus.put(KEY, Activity(title = label, task = "Summary · Gemma${if (backendName.isNotEmpty()) " ($backendName)" else ""}",
                step = step, detail = "${text.length / 4} tokens in · MTP on", progress = f, overall = f, busy = true, model = model,
                stepStartedMs = stepStart, jobStartedMs = jobStart))
        }
        calls = 0; prefillTok = 0; decodeTok = 0; prefillSec = 0.0; decodeSec = 0.0; ttftSum = 0.0; loadMsPending = 0
        var workStart = jobStart
        try {
            report(null, "loading model…", "Loading Gemma model")
            engine(label)
            workStart = System.currentTimeMillis()
            var total = estimateSteps(text.length, maxChars)
            var done = 0
            fun step(msg: String) {
                val f = (done.toFloat() / total).coerceAtMost(0.99f)
                Processing.awaitBlocking(pauseKey) { report(f, "paused", "Paused by user · resumes at step ${done + 1}/$total") }
                report(f, msg, "Step ${done + 1}/$total · $msg")
            }
            if (text.length <= maxChars) { step("summary"); return ask("$instruction\n\n$text").also { done++ } }

            var parts = splitAtLines(text, maxChars - CONTEXT_CHARS)
            var level = 1
            while (true) {
                total = maxOf(total, done + parts.size + 1)
                var carry = ""
                val notes = parts.mapIndexed { i, part ->
                    val span = timeSpan(part)
                    step("${if (level == 1) "transcript" else "merge $level"} part ${i + 1}/${parts.size}${span?.let { " ($it)" } ?: ""}")
                    val prompt = buildString {
                        append(if (level == 1) SummaryPrompts.PART else SummaryPrompts.MERGE)
                        if (carry.isNotEmpty()) append("\n\nContext — notes on the previous part (for continuity only; do not repeat):\n").append(carry)
                        append("\n\nPart ${i + 1} of ${parts.size}${span?.let { ", $it" } ?: ""}:\n").append(part)
                    }
                    val r = ask(prompt).trim().also { done++ }
                    carry = r.takeLast(CONTEXT_CHARS)
                    "Part ${i + 1}${span?.let { " ($it)" } ?: ""}:\n$r"
                }.joinToString("\n\n")
                // Final pass once the notes fit (safety cap: after 4 merge levels use the first maxChars).
                if (notes.length <= maxChars || level >= 4) {
                    step("final summary")
                    val finalInstr = instruction.replace(" Keep it under 150 words.", "") + " " + SummaryPrompts.LONG_FINAL
                    return ask("$finalInstr\n\nNotes from consecutive parts of one recording, in order:\n\n${notes.take(maxChars)}")
                        .also { done++ }
                }
                parts = splitAtLines(notes, maxChars - CONTEXT_CHARS, blockSep = "\n\n")
                level++
            }
        } finally {
            lastRun = GemmaRun(
                backend = backendName, mtp = true, loadMs = loadMsPending, summaryMs = System.currentTimeMillis() - workStart,
                calls = calls, prefillTokens = prefillTok, decodeTokens = decodeTok,
                prefillTps = if (prefillSec > 0) prefillTok / prefillSec else 0.0,
                decodeTps = if (decodeSec > 0) decodeTok / decodeSec else 0.0,
                ttftMs = if (calls > 0) (ttftSum / calls * 1000).toLong() else 0,
            )
            AppStatus.remove(KEY)
        }
    }

    /** Splits into pieces ≤ max chars at line (or block) boundaries; only a single over-long line is cut hard. */
    private fun splitAtLines(t: String, max: Int, blockSep: String = "\n"): List<String> {
        val out = mutableListOf<String>(); val cur = StringBuilder()
        for (unit in t.split(blockSep)) {
            if (cur.isNotEmpty() && cur.length + blockSep.length + unit.length > max) { out += cur.toString(); cur.clear() }
            if (unit.length > max) { unit.chunked(max).forEach { out += it }; continue }
            if (cur.isNotEmpty()) cur.append(blockSep)
            cur.append(unit)
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }

    /** "12:03:10–12:31:55" from the first and last [time] stamps in a part, if any. */
    private fun timeSpan(part: String): String? {
        val stamps = Regex("\\[(\\d{1,2}:\\d{2}(?::\\d{2})?)]").findAll(part).map { it.groupValues[1] }.toList()
        return if (stamps.isEmpty()) null else if (stamps.size == 1) stamps[0] else "${stamps.first()}–${stamps.last()}"
    }

    private fun estimateSteps(len: Int, maxChars: Int): Int {
        var l = len; var steps = 1
        while (l > maxChars) { val parts = (l + maxChars - 1) / maxChars; steps += parts; l = parts * (maxChars / 4) }
        return steps
    }

    override fun close() { engine?.close(); engine = null; AppStatus.gemmaBackend("") }

    companion object {
        private const val TAG = "Gemma"
        private const val KEY = "gemma"
        /** Room reserved in each part's prompt for the previous part's notes. */
        private const val CONTEXT_CHARS = 1200
        @PublishedApi internal val gate = Semaphore(1)

        /** Serializes Gemma use across live sessions, test files and the day-summary worker. */
        inline fun <T> session(ctx: Context, block: (GemmaSummarizer) -> T): T {
            if (!gate.tryAcquire()) {
                AppStatus.put("gemma-wait", Activity("Gemma", "Waiting: another summary is running", null, true))
                try { gate.acquire() } finally { AppStatus.remove("gemma-wait") }
            }
            try { return GemmaSummarizer(ctx).use(block) } finally { gate.release() }
        }
    }
}

object SummaryPrompts {
    const val CLIP = "Summarize this transcript of ambient audio from a work day in concise bullet points. " +
        "Include decisions, action items and names. Do not invent details. Keep it under 150 words."
    /** One part of a long recording (first pass). */
    const val PART = "You are taking notes on one part of a long recording (ambient audio from a work day). " +
        "Write concise bullet notes for THIS part only: topics, decisions, action items with owners, names, numbers, " +
        "and open questions, with approximate times. Use the context only to keep names and threads consistent. Do not invent details."
    /** Merging notes when a very long recording needs more than one pass. */
    const val MERGE = "Condense these notes from consecutive parts of one long recording into shorter bullet notes. " +
        "Keep every decision, action item, name and number; drop repetition. Keep approximate times."
    /** Appended to the final instruction when the summary is built from part notes. */
    const val LONG_FINAL = "This is a long recording: you may use up to 350 words, grouped by topic, " +
        "followed by a short timeline and a list of action items."
    const val DAY = "Write an end-of-day summary from these time-stamped notes: " +
        "key topics, decisions, action items, and a short timeline."
}
