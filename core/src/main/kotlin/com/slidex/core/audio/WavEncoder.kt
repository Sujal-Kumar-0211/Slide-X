package com.slidex.core.audio

import kotlin.math.sqrt

/**
 * Pure-Kotlin PCM16 -> RIFF/WAVE encoder and RMS energy helper.
 * Zero Android dependencies so it stays testable on JVM and KMP-ready.
 */
object WavEncoder {

    fun encodePcm16Mono(
        samples: ShortArray,
        sampleCount: Int = samples.size,
        sampleRateHz: Int = 16_000
    ): ByteArray {
        val safeCount = sampleCount.coerceIn(0, samples.size)
        val pcmBytes = ByteArray(safeCount * 2)
        var outIdx = 0
        for (i in 0 until safeCount) {
            val s = samples[i].toInt()
            pcmBytes[outIdx++] = (s and 0xFF).toByte()
            pcmBytes[outIdx++] = ((s ushr 8) and 0xFF).toByte()
        }
        return encodePcm16Mono(pcmBytes, sampleRateHz)
    }

    fun encodePcm16Mono(
        pcmBytes: ByteArray,
        sampleRateHz: Int = 16_000
    ): ByteArray {
        val channels = 1
        val bitsPerSample = 16
        val byteRate = sampleRateHz * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val dataSize = pcmBytes.size
        val riffSize = 36 + dataSize

        val out = ByteArray(44 + dataSize)
        // "RIFF"
        out[0] = 'R'.code.toByte(); out[1] = 'I'.code.toByte(); out[2] = 'F'.code.toByte(); out[3] = 'F'.code.toByte()
        writeIntLE(out, 4, riffSize)
        // "WAVE"
        out[8] = 'W'.code.toByte(); out[9] = 'A'.code.toByte(); out[10] = 'V'.code.toByte(); out[11] = 'E'.code.toByte()
        // "fmt "
        out[12] = 'f'.code.toByte(); out[13] = 'm'.code.toByte(); out[14] = 't'.code.toByte(); out[15] = ' '.code.toByte()
        writeIntLE(out, 16, 16) // PCM subchunk size
        writeShortLE(out, 20, 1) // AudioFormat = PCM (1)
        writeShortLE(out, 22, channels)
        writeIntLE(out, 24, sampleRateHz)
        writeIntLE(out, 28, byteRate)
        writeShortLE(out, 32, blockAlign)
        writeShortLE(out, 34, bitsPerSample)
        // "data"
        out[36] = 'd'.code.toByte(); out[37] = 'a'.code.toByte(); out[38] = 't'.code.toByte(); out[39] = 'a'.code.toByte()
        writeIntLE(out, 40, dataSize)
        System.arraycopy(pcmBytes, 0, out, 44, dataSize)
        return out
    }

    fun computeRms(samples: ShortArray, count: Int): Double {
        val safeCount = count.coerceIn(0, samples.size)
        if (safeCount == 0) return 0.0
        var sumSq = 0.0
        for (i in 0 until safeCount) {
            val v = samples[i].toDouble()
            sumSq += v * v
        }
        return sqrt(sumSq / safeCount)
    }

    private fun writeIntLE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun writeShortLE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }
}
