package com.localvoice.whisper

data class WhisperSegment(val startMs: Long, val endMs: Long, val text: String)

/** Wraps a native whisper.cpp context. Not thread-safe: call from one thread at a time. */
class WhisperContext private constructor(private var handle: Long) : AutoCloseable {

    /** @param prompt text that came just before this audio (previous chunk); empty for none. */
    fun transcribe(pcm16kMono: FloatArray, threads: Int = DEFAULT_THREADS, lang: String = "en", prompt: String = ""): List<WhisperSegment> {
        check(handle != 0L) { "closed" }
        // Max throttle: raise this thread (ggml worker threads inherit it) to top priority.
        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }
        return nativeTranscribe(handle, pcm16kMono, threads, lang, prompt).lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull {
                val p = it.split('|', limit = 3)
                if (p.size < 3) null else WhisperSegment(p[0].toLong(), p[1].toLong(), p[2].trim())
            }.toList()
    }

    override fun close() { if (handle != 0L) { nativeFree(handle); handle = 0 } }

    private external fun nativeFree(h: Long)
    private external fun nativeTranscribe(h: Long, a: FloatArray, t: Int, l: String, prompt: String): String
    private external fun nativeInit(path: String): Long

    companion object {
        /** 8s Gen 4 has 6 performance cores (1+3+2) and 2 efficiency cores; skip the slow ones. */
        val DEFAULT_THREADS = minOf(6, Runtime.getRuntime().availableProcessors())
        init { System.loadLibrary("whisper_jni") }
        fun create(modelPath: String): WhisperContext {
            val ctx = WhisperContext(0)
            val h = ctx.nativeInit(modelPath)
            require(h != 0L) { "Failed to load Whisper model: $modelPath" }
            ctx.handle = h
            return ctx
        }
    }
}
