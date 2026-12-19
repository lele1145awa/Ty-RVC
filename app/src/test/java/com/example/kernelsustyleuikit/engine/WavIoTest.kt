package com.example.kernelsustyleuikit.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

class WavIoTest {

    private fun tempPath(name: String): String =
        File.createTempFile("wavio_$name", ".wav").absolutePath

    @Test
    fun pcm16RoundTrip() {
        val path = tempPath("rt")
        try {
            val sr = 44100
            val pcm = FloatArray(sr / 10) { i -> (0.5 * sin(2.0 * PI * 440.0 * i / sr)).toFloat() }
            WavIo.write(path, Pcm(pcm, sr))

            val back = WavIo.read(path)
            assertEquals(sr, back.sampleRate)
            assertEquals(pcm.size, back.samples.size)
            var maxDiff = 0f
            for (i in pcm.indices) {
                val d = kotlin.math.abs(pcm[i] - back.samples[i])
                if (d > maxDiff) maxDiff = d
            }
            // 量化误差 ≤ 0.5/32768 ≈ 1.53e-5 (峰值0.5 < 0.99 不触发归一化缩放)
            assertTrue("maxDiff=$maxDiff", maxDiff < 2e-5f)
        } finally {
            File(path).delete()
        }
    }

    @Test
    fun loudInputIsNormalizedOnWrite() {
        val path = tempPath("norm")
        try {
            // 峰值2.0 → audio_max = 2/0.99 > 1 → 缩放使峰值 ≤0.99
            val pcm = FloatArray(1000) { if (it % 500 == 0) 2f else 0.1f }
            WavIo.write(path, Pcm(pcm, 16000))
            val back = WavIo.read(path)
            var peak = 0f
            for (v in back.samples) if (kotlin.math.abs(v) > peak) peak = kotlin.math.abs(v)
            assertTrue("peak=$peak", peak <= 0.991f && peak > 0.9f)
        } finally {
            File(path).delete()
        }
    }

    @Test
    fun rejectsNonWav() {
        val path = tempPath("bad")
        try {
            File(path).writeBytes("NOT A WAV FILE AT ALL....".toByteArray())
            var thrown = false
            try {
                WavIo.read(path)
            } catch (e: WavIo.WavException) {
                thrown = true
            }
            assertTrue("应抛出 WavException", thrown)
        } finally {
            File(path).delete()
        }
    }

    /** 构造 WAV 字节: 可变 fmt (format/bits/是否 EXTENSIBLE) + 采样数据; dataSizeField 可覆写 (流式WAV声明0) */
    private fun buildWav(
        format: Int,
        bits: Int,
        sampleRate: Int,
        channels: Int,
        data: ByteArray,
        extensible: Boolean = false,
        dataSizeField: Int = data.size,
    ): ByteArray {
        val fmtSize = if (extensible) 40 else 16
        val bb = java.nio.ByteBuffer.allocate(12 + 8 + fmtSize + 8 + data.size)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray(Charsets.US_ASCII))
        bb.putInt(20 + fmtSize + data.size) // RIFF size = 文件长-8
        bb.put("WAVE".toByteArray(Charsets.US_ASCII))
        bb.put("fmt ".toByteArray(Charsets.US_ASCII))
        bb.putInt(fmtSize)
        bb.putShort((if (extensible) 0xFFFE else format).toShort())
        bb.putShort(channels.toShort())
        bb.putInt(sampleRate)
        bb.putInt(sampleRate * channels * bits / 8)
        bb.putShort((channels * bits / 8).toShort())
        bb.putShort(bits.toShort())
        if (extensible) {
            bb.putShort(22)               // cbSize
            bb.putShort(bits.toShort())   // ValidBitsPerSample
            bb.putInt(0x4)                // ChannelMask (mono)
            bb.putShort(format.toShort()) // SubFormat GUID 首2字节 = 真实格式码
            bb.put(ByteArray(14))         // GUID 余下 (读取端跳过)
        }
        bb.put("data".toByteArray(Charsets.US_ASCII))
        bb.putInt(dataSizeField)
        bb.put(data)
        return bb.array()
    }

    @Test
    fun readsPcm24() {
        val path = tempPath("p24")
        try {
            val ref = intArrayOf(0, 8388607, -8388608, 4194304)
            val data = ByteArray(ref.size * 3)
            for (i in ref.indices) {
                data[i * 3] = (ref[i] and 0xFF).toByte()
                data[i * 3 + 1] = ((ref[i] shr 8) and 0xFF).toByte()
                data[i * 3 + 2] = ((ref[i] shr 16) and 0xFF).toByte()
            }
            File(path).writeBytes(buildWav(1, 24, 48000, 1, data))
            val pcm = WavIo.read(path)
            assertEquals(48000, pcm.sampleRate)
            assertEquals(4, pcm.samples.size)
            assertEquals(0f, pcm.samples[0], 1e-7f)
            assertEquals(8388607f / 8388608f, pcm.samples[1], 1e-6f)
            assertEquals(-1f, pcm.samples[2], 1e-7f)
            assertEquals(0.5f, pcm.samples[3], 1e-6f)
        } finally {
            File(path).delete()
        }
    }

    @Test
    fun readsExtensible16() {
        val path = tempPath("ext")
        try {
            val data = ByteArray(8)
            val bb = java.nio.ByteBuffer.wrap(data).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            bb.putShort(16384)
            bb.putShort(-16384)
            bb.putShort(0)
            bb.putShort(32767)
            File(path).writeBytes(buildWav(1, 16, 32000, 1, data, extensible = true))
            val pcm = WavIo.read(path)
            assertEquals(32000, pcm.sampleRate)
            assertEquals(4, pcm.samples.size)
            assertEquals(0.5f, pcm.samples[0], 1e-6f)
            assertEquals(-0.5f, pcm.samples[1], 1e-6f)
            assertEquals(0f, pcm.samples[2], 0f)
            assertTrue("s3=${pcm.samples[3]}", pcm.samples[3] > 0.999f)
        } finally {
            File(path).delete()
        }
    }

    @Test
    fun readsPcm8() {
        val path = tempPath("p8")
        try {
            val data = byteArrayOf(-128, 0, -1, -64) // 无符号语义:128,0,255,192
            File(path).writeBytes(buildWav(1, 8, 8000, 1, data))
            val pcm = WavIo.read(path)
            assertEquals(8000, pcm.sampleRate)
            assertEquals(4, pcm.samples.size)
            assertEquals(0f, pcm.samples[0], 0f)
            assertEquals(-1f, pcm.samples[1], 0f)
            assertTrue("s2=${pcm.samples[2]}", pcm.samples[2] > 0.99f)
            assertEquals(0.5f, pcm.samples[3], 1e-6f)
        } finally {
            File(path).delete()
        }
    }

    @Test
    fun stereoIsMixedDownToMono() {
        // 多声道混单 (KDoc 承诺的特性): 逐帧取声道平均
        val path = tempPath("stereo")
        try {
            val pairs = intArrayOf(
                0, 0,
                32767, 32767,
                -32768, -32768,
                16384, -16384,
                32767, -32768,
            )
            val data = ByteArray(pairs.size * 2)
            val bb = java.nio.ByteBuffer.wrap(data).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (v in pairs) bb.putShort(v.toShort())
            File(path).writeBytes(buildWav(1, 16, 44100, 2, data))
            val pcm = WavIo.read(path)
            assertEquals(44100, pcm.sampleRate)
            assertEquals(5, pcm.samples.size)
            assertEquals(0f, pcm.samples[0], 0f)
            assertEquals(32767f / 32768f, pcm.samples[1], 1e-6f)
            assertEquals(-1f, pcm.samples[2], 1e-6f)
            assertEquals(0f, pcm.samples[3], 0f)
            assertTrue("s4=${pcm.samples[4]}", kotlin.math.abs(pcm.samples[4]) < 1e-4f)
        } finally {
            File(path).delete()
        }
    }

    @Test
    fun streamedWavWithDeclaredZeroSizeStillReads() {
        // 流式录制的 WAV: data 块声明 size=0 → 读到文件尾 (size in1..avail 为 false 时走 avail)
        val path = tempPath("stream")
        try {
            val pcmIn = FloatArray(1000) { (it % 100) / 100f - 0.5f }
            val data = ByteArray(pcmIn.size * 2)
            val bb = java.nio.ByteBuffer.wrap(data).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (v in pcmIn) bb.putShort((v * 32767f).toInt().toShort())
            File(path).writeBytes(buildWav(1, 16, 16000, 1, data, dataSizeField = 0))
            val pcm = WavIo.read(path)
            assertEquals(16000, pcm.sampleRate)
            assertEquals(pcmIn.size, pcm.samples.size)
            var maxDiff = 0f
            for (i in pcmIn.indices) {
                val d = kotlin.math.abs(pcmIn[i] - pcm.samples[i])
                if (d > maxDiff) maxDiff = d
            }
            // 量化误差上界: 写入按×32767截断 + 读回按/32768 → ≤1/32767+1/32768 ≈6.1e-5
            assertTrue("maxDiff=$maxDiff", maxDiff < 6.2e-5f)
        } finally {
            File(path).delete()
        }
    }

    @Test
    fun largeFileWriteCrossesChunkBoundaries() {
        // WavIo.write 分块写出 (1M采样/块) 的边界完整性:2.5M采样→3块,
        // 块边界 (1048576 /2097152) 与首尾都必须无损坏 — round40 流式化的回归护栏
        val path = tempPath("big")
        try {
            val n = 2_500_000
            val pcm = FloatArray(n) { i -> ((i % 1000) / 1000f - 0.5f) * 0.8f }
            WavIo.write(path, Pcm(pcm, 16000))
            assertEquals("头44B+2B/采样", 44L + n * 2L, File(path).length())
            val back = WavIo.read(path)
            assertEquals(n, back.samples.size)
            val probes = intArrayOf(0, 1, 1_048_575, 1_048_576, 1_048_577, 2_097_151, 2_097_152, n - 1)
            for (i in probes) {
                val d = kotlin.math.abs(pcm[i] - back.samples[i])
                assertTrue("i=$i diff=$d", d < 6.2e-5f)
            }
        } finally {
            File(path).delete()
        }
    }

    /** StreamWriter (round305 实时录音): 分块写→close回填RIFF/data大小 → read往返一致 */
    @Test
    fun streamWriterRoundTripAfterClose() {
        val path = tempPath("sw")
        try {
            val sr = 48000
            val pcm = FloatArray(4800) { i -> (0.4 * sin(2.0 * PI * 220.0 * i / sr)).toFloat() }
            WavIo.StreamWriter(path, sr).use { w ->
                w.write(pcm.copyOfRange(0, 1600))
                w.write(pcm.copyOfRange(1600, 3200))
                w.write(pcm.copyOfRange(3200, 4800))
            }
            assertEquals("头44B+2B/采样", 44L + pcm.size * 2L, File(path).length())
            val back = WavIo.read(path)
            assertEquals(sr, back.sampleRate)
            assertEquals(pcm.size, back.samples.size)
            var maxDiff = 0f
            for (i in pcm.indices) {
                val d = kotlin.math.abs(pcm[i] - back.samples[i])
                if (d > maxDiff) maxDiff = d
            }
            // StreamWriter固定scale=32768 (无峰值归一) → 量化误差 ≤0.5/32768≈1.53e-5
            assertTrue("maxDiff=$maxDiff", maxDiff < 2e-5f)
        } finally {
            File(path).delete()
        }
    }

    /** 未close也能读 (data声明0→按实际长度截断): 录制中途崩溃的文件可抢救 */
    @Test
    fun streamWriterReadableBeforeClose() {
        val path = tempPath("sw_open")
        try {
            val w = WavIo.StreamWriter(path, 16000)
            w.write(FloatArray(8000) { (it % 100) / 100f - 0.5f })
            val mid = WavIo.read(path)
            assertEquals("未封口应可读", 8000, mid.samples.size)
            w.close()
            val back = WavIo.read(path)
            assertEquals(8000, back.samples.size)
            assertEquals(16000, back.sampleRate)
        } finally {
            File(path).delete()
        }
    }

    /** 固定文件名复用必须截断旧内容 (新会话覆盖旧录音的防线) */
    @Test
    fun streamWriterTruncatesOnReuse() {
        val path = tempPath("sw_reuse")
        try {
            WavIo.StreamWriter(path, 16000).use { it.write(FloatArray(50_000) { 0.1f }) }
            val bigLen = File(path).length()
            WavIo.StreamWriter(path, 16000).use { it.write(FloatArray(100) { 0.2f }) }
            assertEquals("复用必须截断旧内容", 44L + 200L, File(path).length())
            assertTrue("新文件应远小于旧文件 ($bigLen)", File(path).length() < bigLen)
            assertEquals(100, WavIo.read(path).samples.size)
        } finally {
            File(path).delete()
        }
    }
}
