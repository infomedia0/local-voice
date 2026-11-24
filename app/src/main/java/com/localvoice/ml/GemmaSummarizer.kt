package com.localvoice.ml

import android.content.Context
import com.google.ai.edge.litertlm.*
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

    private fun engine(label: String): Engine = engine ?: run {
        AppStatus.put(KEY, Activity("Gemma", "Loading model for $label…", null, true, model))
        val path = ModelStore.gemmaFile(ctx).path
        val cache = ctx.cacheDir.path
        // Multi-Token Prediction (speculative decoding): up to ~2.2x decode on GPU per Google's docs.
        val mtp = SpeculativeDecodingConfig(SpeculativeDecodingMode.ON)
        val build = { backend: Backend ->
            Engine(EngineConfig(modelPath = path, backend = backend, cacheDir = cache, speculativeDecodingConfig = mtp)).also { it.initialize() }
        }
        val e = runCatching { build(Backend.GPU()).also { backendName = "GPU" } }
            .onFailure { AppLog.e(ctx, TAG, "GPU backend failed, falling back to CPU", it) }
            .getOrNull() ?: build(Backend.CPU()).also { backendName = "CPU" }
        AppStatus.gemmaBackend(backendName)
        AppLog.i(ctx, TAG, "Gemma loaded on $backendName ($model)")
        e.also { engine = it }
    }

    private fun ask(prompt: String): String =
        engine?.createConversation()?.use { it.sendMessage(prompt).toString() } ?: error("engine not loaded")

    /** Map-reduce over long text so each call fits Gemma's context. onProgress(fraction?, detail). */
    fun summarize(text: String, instruction: String, label: String, maxChars: Int = 9000,
                  onProgress: (Float?, String) -> Unit = { _, _ -> }): String {
        fun report(f: Float?, msg: String) {
            onProgress(f, msg)
            AppStatus.put(KEY, Activity("Gemma · $backendName".trimEnd(' ', '·'), "Summarizing $label · $msg", f, true, model))
        }
        try {
            report(null, "loading model…")
            engine(label)
            var cur = text; var level = 1
            val total = estimateSteps(text.length, maxChars)
            var done = 0
            fun step(msg: String) = report((done.toFloat() / total).coerceAtMost(0.99f), msg)
            while (cur.length > maxChars) {
                val parts = cur.chunked(maxChars)
                cur = parts.mapIndexed { i, part ->
                    step("pass $level, part ${i + 1}/${parts.size}")
                    ask("$instruction\n\n$part").also { done++ }
                }.joinToString("\n\n")
                level++
            }
            step("final summary…")
            return ask("$instruction\n\n$cur").also { done++ }
        } finally { AppStatus.remove(KEY) }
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
    const val DAY = "Write an end-of-day summary from these time-stamped notes: " +
        "key topics, decisions, action items, and a short timeline."
}
