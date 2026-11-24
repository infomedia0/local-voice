package com.localvoice.ml

import com.localvoice.whisper.WhisperSegment
import kotlin.math.max
import kotlin.math.min

/**
 * Splits a 16 kHz mono stream into Whisper windows (≤ 30 s total):
 *  - each window holds up to 29 s of new audio, cut at the quietest 100 ms in its last 3 s
 *    (so words are rarely split), and
 *  - starts with the last 1 s of the previous window (overlap), so a word on the boundary is heard whole.
 * [onChunk] gets (pcm, startSample of pcm[0] in the stream, overlapSamples at the front).
 */
class Chunker(private val onChunk: (pcm: FloatArray, startSample: Long, overlapSamples: Int) -> Unit) {
    companion object {
        const val RATE = 16000
        const val OVERLAP = RATE            // 1 s
        const val MAX_NEW = RATE * 29       // + 1 s overlap = 30 s, Whisper's native window
        private const val SEARCH = RATE * 3 // look for a pause in the last 3 s
        private const val FRAME = RATE / 10 // 100 ms
    }
    private val buf = FloatArray(MAX_NEW)
    private var n = 0
    private var bufStart = 0L               // stream sample index of buf[0]
    private var tail = FloatArray(0)        // overlap carried into the next window

    /** Fraction of the next window already filled (for the "next chunk in Ns" display). */
    fun fill() = n.toFloat() / MAX_NEW

    fun push(x: FloatArray, len: Int = x.size) {
        var i = 0
        while (i < len) {
            val take = min(len - i, MAX_NEW - n)
            System.arraycopy(x, i, buf, n, take); n += take; i += take
            if (n == MAX_NEW) emit(quietestCut())
        }
    }

    /** Emit whatever is left (end of recording / file). Ignores < 0.5 s of new audio. */
    fun flush() { if (n > RATE / 2) emit(n) else n = 0 }

    private fun quietestCut(): Int {
        var best = MAX_NEW; var bestE = Double.MAX_VALUE
        var f = MAX_NEW - SEARCH
        while (f + FRAME <= MAX_NEW) {
            var e = 0.0
            for (j in f until f + FRAME) e += buf[j] * buf[j]
            if (e < bestE) { bestE = e; best = f + FRAME / 2 }
            f += FRAME / 2
        }
        return best
    }

    private fun emit(cut: Int) {
        val pcm = FloatArray(tail.size + cut)
        System.arraycopy(tail, 0, pcm, 0, tail.size)
        System.arraycopy(buf, 0, pcm, tail.size, cut)
        onChunk(pcm, bufStart - tail.size, tail.size)
        tail = buf.copyOfRange(max(0, cut - OVERLAP), cut)
        System.arraycopy(buf, cut, buf, 0, n - cut)
        n -= cut; bufStart += cut
    }
}

/**
 * Carries text context between Whisper windows:
 *  - [prompt]: the last ~200 characters already transcribed, passed as Whisper's initial prompt;
 *  - [accept]: drops segments that lie inside the overlap and words repeated from the previous window.
 */
class TranscriptContext {
    private var recent = ""

    fun prompt(): String {
        val t = recent.takeLast(200)
        val sp = t.indexOf(' ')
        return if (recent.length > 200 && sp in 0..40) t.substring(sp + 1) else t
    }

    fun accept(segs: List<WhisperSegment>, overlapMs: Long): List<WhisperSegment> {
        val kept = segs.filter { it.text.isNotBlank() && !it.text.trim().startsWith("[") }
            .filter { overlapMs == 0L || it.endMs > overlapMs - 150 }
            .map { it.copy(text = it.text.trim()) }
            .toMutableList()
        if (overlapMs > 0 && kept.isNotEmpty()) {
            val stripped = stripRepeat(recent, kept[0].text)
            if (stripped.isBlank()) kept.removeAt(0) else kept[0] = kept[0].copy(text = stripped)
        }
        if (kept.isNotEmpty()) recent = (recent + " " + kept.joinToString(" ") { it.text }).takeLast(1000).trim()
        return kept
    }

    /** Removes leading words of [next] that repeat the last words of [prev] (from the 1 s overlap). */
    private fun stripRepeat(prev: String, next: String): String {
        fun norm(w: String) = w.lowercase().filter { it.isLetterOrDigit() }
        val p = prev.split(Regex("\\s+")).filter { it.isNotBlank() }.takeLast(12).map(::norm)
        val words = next.split(Regex("\\s+")).filter { it.isNotBlank() }
        val q = words.map(::norm)
        for (k in min(p.size, q.size) downTo 1) {
            if (p.takeLast(k) == q.take(k) && (k >= 2 || q[0].length > 3)) return words.drop(k).joinToString(" ")
        }
        return next
    }
}
