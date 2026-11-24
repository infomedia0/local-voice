package com.localvoice.audio

import java.io.File
import java.io.RandomAccessFile

/** Streams 16 kHz mono PCM16 to a WAV file; header patched on close. */
class WavWriter(val file: File, private val rate: Int = 16000) {
    private val raf = RandomAccessFile(file, "rw").also { it.write(ByteArray(44)) }
    private var bytes = 0L

    fun write(pcm: ShortArray, len: Int) {
        val b = ByteArray(len * 2)
        for (i in 0 until len) { b[2 * i] = pcm[i].toByte(); b[2 * i + 1] = (pcm[i].toInt() shr 8).toByte() }
        raf.write(b); bytes += b.size
    }

    fun close() {
        fun le(v: Long, n: Int) = ByteArray(n) { ((v shr (8 * it)) and 0xff).toByte() }
        raf.seek(0)
        raf.write("RIFF".toByteArray()); raf.write(le(36 + bytes, 4))
        raf.write("WAVEfmt ".toByteArray()); raf.write(le(16, 4)); raf.write(le(1, 2)); raf.write(le(1, 2))
        raf.write(le(rate.toLong(), 4)); raf.write(le(rate * 2L, 4)); raf.write(le(2, 2)); raf.write(le(16, 2))
        raf.write("data".toByteArray()); raf.write(le(bytes, 4))
        raf.close()
    }
}
