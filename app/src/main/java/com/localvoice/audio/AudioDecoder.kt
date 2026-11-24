package com.localvoice.audio

import android.content.Context
import android.media.*
import android.net.Uri
import kotlin.math.floor

/** Decodes any Android-supported audio/video file to 16 kHz mono float PCM, streamed in blocks. */
object AudioDecoder {
    private class Resampler(srcRate: Int) {
        private val step = srcRate / 16000.0
        private var pos = 0.0
        private var last = 0f
        fun process(x: FloatArray): FloatArray {
            val n = x.size
            val out = ArrayList<Float>((n / step).toInt() + 2)
            while (floor(pos).toInt() + 1 <= n - 1) {
                val i = floor(pos).toInt(); val f = (pos - i).toFloat()
                val a = if (i < 0) last else x[i]
                out.add(a * (1 - f) + x[i + 1] * f)
                pos += step
            }
            pos -= n; last = x[n - 1]
            return out.toFloatArray()
        }
    }

    fun durationMs(ctx: Context, uri: Uri): Long? = runCatching {
        val ex = MediaExtractor().apply { setDataSource(ctx, uri, null) }
        try {
            (0 until ex.trackCount).map { ex.getTrackFormat(it) }
                .firstOrNull { it.getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") && it.containsKey(MediaFormat.KEY_DURATION) }
                ?.getLong(MediaFormat.KEY_DURATION)?.div(1000)
        } finally { ex.release() }
    }.getOrNull()

    fun decode(ctx: Context, uri: Uri, onBlock: (FloatArray) -> Unit) {
        val ex = MediaExtractor().apply { setDataSource(ctx, uri, null) }
        val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
            ?: error("No audio track in file")
        ex.selectTrack(track)
        val fmt = ex.getTrackFormat(track)
        val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(fmt, null, null, 0); codec.start()
        var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var rs = Resampler(rate)
        val info = MediaCodec.BufferInfo()
        var inDone = false; var outDone = false
        try {
            while (!outDone) {
                if (!inDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val of = codec.outputFormat
                        val nr = of.getInteger(MediaFormat.KEY_SAMPLE_RATE); val nc = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        if (nr != rate) { rate = nr; rs = Resampler(rate) }
                        ch = nc
                    }
                    o >= 0 -> {
                        val sb = codec.getOutputBuffer(o)!!.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
                        val frames = info.size / 2 / ch
                        if (frames > 0) {
                            val mono = FloatArray(frames)
                            for (f in 0 until frames) {
                                var s = 0f
                                for (c in 0 until ch) s += sb.get(f * ch + c) / 32768f
                                mono[f] = s / ch
                            }
                            val r = rs.process(mono)
                            if (r.isNotEmpty()) onBlock(r)
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                    }
                }
            }
        } finally { codec.stop(); codec.release(); ex.release() }
    }
}
