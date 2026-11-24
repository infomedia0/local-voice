package com.localvoice.audio

import kotlin.math.sqrt

object Vad {
    /** Cheap energy gate: true if the window likely contains speech. */
    fun hasSpeech(pcm: FloatArray, threshold: Float = 0.008f): Boolean {
        val frame = 1600 // 100 ms
        var loud = 0; var n = 0
        var i = 0
        while (i + frame <= pcm.size) {
            var s = 0f
            for (j in i until i + frame) s += pcm[j] * pcm[j]
            if (sqrt(s / frame) > threshold) loud++
            n++; i += frame
        }
        return n > 0 && loud.toFloat() / n > 0.05f
    }
}
