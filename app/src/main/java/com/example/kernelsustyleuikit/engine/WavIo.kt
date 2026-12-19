package com.example.kernelsustyleuikit.engine

import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.roundToInt

/** 单声道 PCM 音频 (Float, 标称 [-1,1]; 允许越界, 写出 WAV 时按 pipeline 规则归一化) */
class Pcm(val samples: FloatArray, val sampleRate: Int)

/**
 * WAV 读写 (PCM8/16/24/32-int、IEEE Float32、WAVE_FORMAT_EXTENSIBLE; 多声道自动混单声道)。
 * 写出归一化与 rvc_src/infer/vc/pipeline.py 尾部一致:
 * audio_max = peak/0.99, 若 >1 则整体缩放使峰值 ≤0.99。
 */
object WavIo {

    class WavException(message: String) : Exception(message)

    fun read(path: String): Pcm {
        RandomAccessFile(path, "r").use { raf ->
            if (readTag(raf) != "RIFF") throw WavException("不是 WAV 文件: 缺少 RIFF 头")
            raf.skipBytes(4) // RIFF size (LE, 不校验)
            if (readTag(raf) != "WAVE") throw WavException("不是 WAV 文件: 缺少 WAVE")

            var format = -1
            var channels = 0
            var sampleRate = 0
            var bits = 0
            var dataOffset = -1L
            var dataSize = 0

            while (raf.filePointer + 8 <= raf.length()) {
                val id = readTag(raf)
                val size = readLeInt(raf)
                if (id == "fmt ") {
                    if (size < 16) throw WavException("WAV fmt 块损坏 (size=$size)")
                    format = readLeShort(raf)
                    channels = readLeShort(raf)
                    sampleRate = readLeInt(raf)
                    raf.skipBytes(4)  // byte rate
                    raf.skipBytes(2)  // block align
                    bits = readLeShort(raf)
                    if (format == 0xFFFE && size >= 40) {
                        // WAVE_FORMAT_EXTENSIBLE: 真实编码在尾部 SubFormat GUID 首2字节
                        raf.skipBytes(4) // cbSize(2) + ValidBitsPerSample(2)
                        raf.skipBytes(4) // ChannelMask
                        format = readLeShort(raf) // SubFormat GUID head = 真实格式码
                        raf.skipBytes(size - 26) // GUID 剩余14字节 + 尾随
                    } else if (size > 16) raf.skipBytes(size - 16) // 扩展 fmt 字段
                } else if (id == "data") {
                    dataOffset = raf.filePointer
                    val avail = (raf.length() - raf.filePointer).toInt()
                    dataSize = if (size in 1..avail) size else avail // 流式WAV声明越界时截断
                    break
                } else {
                    if (size < 0) break
                    raf.skipBytes(size + (size and 1)) // 块按偶数字节对齐
                }
            }

            if (dataOffset < 0 || dataSize <= 0) throw WavException("WAV 缺少 data 块")
            if (sampleRate <= 0 || channels <= 0) throw WavException("WAV fmt 块无效")
            val bytes = ByteArray(dataSize)
            raf.seek(dataOffset)
            raf.readFully(bytes)

            val frames = dataSize / (channels * (bits / 8))
            if (frames <= 0) throw WavException("WAV data 为空")
            return when {
                format == 1 && bits == 16 -> {
                    val sb = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    val out = FloatArray(frames)
                    for (f in 0 until frames) {
                        var acc = 0
                        for (c in 0 until channels) acc += sb.get(f * channels + c).toInt()
                        out[f] = acc / (channels * 32768f)
                    }
                    Pcm(out, sampleRate)
                }
                format == 3 && bits == 32 -> {
                    val fb = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                    val out = FloatArray(frames)
                    for (f in 0 until frames) {
                        var acc = 0f
                        for (c in 0 until channels) acc += fb.get(f * channels + c)
                        out[f] = acc / channels
                    }
                    Pcm(out, sampleRate)
                }
                format == 1 && bits == 32 -> {
                    val ib = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer()
                    val out = FloatArray(frames)
                    for (f in 0 until frames) {
                        var acc = 0L
                        for (c in 0 until channels) acc += ib.get(f * channels + c).toLong()
                        out[f] = (acc / (channels * 2147483648.0)).toFloat()
                    }
                    Pcm(out, sampleRate)
                }
                format == 1 && bits == 24 -> {
                    val out = FloatArray(frames)
                    var p = 0
                    for (f in 0 until frames) {
                        var acc = 0
                        for (c in 0 until channels) {
                            val b0 = bytes[p].toInt() and 0xFF
                            val b1 = (bytes[p + 1].toInt() and 0xFF) shl 8
                            val b2 = bytes[p + 2].toInt() shl 16 // 高字节带符号 → 自动符号扩展到32位
                            p += 3
                            acc += b2 or b1 or b0
                        }
                        out[f] = acc / (channels * 8388608f)
                    }
                    Pcm(out, sampleRate)
                }
                format == 1 && bits == 8 -> {
                    val out = FloatArray(frames)
                    var p = 0
                    for (f in 0 until frames) {
                        var acc = 0
                        for (c in 0 until channels) {
                            acc += (bytes[p].toInt() and 0xFF) - 128 // 无符号8位:128=0
                            p++
                        }
                        out[f] = acc / (channels * 128f)
                    }
                    Pcm(out, sampleRate)
                }
                else -> throw WavException("不支持的 WAV 编码: format=$format, bits=$bits")
            }
        }
    }

    fun write(path: String, pcm: Pcm) {
        val n = pcm.samples.size
        if (n == 0) throw WavException("待写出的音频为空")
        var peak = 0f
        for (v in pcm.samples) {
            val a = abs(v)
            if (a > peak) peak = a
        }
        var scale = 32768f
        val audioMax = peak / 0.99f
        if (audioMax > 1f) scale = 32768f / audioMax

        val dataBytes = n * 2
        java.io.File(path).outputStream().use { out ->
            val header = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray(Charsets.US_ASCII))
            header.putInt(36 + dataBytes)
            header.put("WAVE".toByteArray(Charsets.US_ASCII))
            header.put("fmt ".toByteArray(Charsets.US_ASCII))
            header.putInt(16)
            header.putShort(1)      // PCM
            header.putShort(1)      // mono
            header.putInt(pcm.sampleRate)
            header.putInt(pcm.sampleRate * 2) // byte rate
            header.putShort(2)      // block align
            header.putShort(16)     // bits
            header.put("data".toByteArray(Charsets.US_ASCII))
            header.putInt(dataBytes)
            out.write(header.array())

            // 分块写出: 单块大 ByteBuffer 在长音频时 (10min≈115MB) 会顶爆堆 → 每次1M采样(2MB)
            val chunk = 1_048_576
            var off = 0
            while (off < n) {
                val len = minOf(chunk, n - off)
                val buf = java.nio.ByteBuffer.allocate(len * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                for (i in off until off + len) {
                    buf.putShort((pcm.samples[i] * scale).roundToInt().coerceIn(-32768, 32767).toShort())
                }
                out.write(buf.array(), 0, len * 2)
                off += len
            }
        }
    }

    /**
     * 流式 WAV 写出 (round305 实时录音): 边写边落盘, close() 回填 RIFF/data 大小。
     * 与 write() 的区别: ①整段缓冲会随会话时长线性涨内存 → 流式 ②无峰值归一 (流式不知道
     * 未来峰值; 实时信号本就 ≤1, 固定 scale=32768 并 clamp) ③固定文件名复用 → init 截断旧内容。
     * 未 close 的文件也能被 read() 读出 (dataSize 声明0时 read 按实际长度截断)。
     */
    class StreamWriter(path: String, private val sampleRate: Int) : java.io.Closeable {
        private val raf = RandomAccessFile(path, "rw")
        private var dataBytes = 0L

        init {
            raf.setLength(0) // RandomAccessFile 不自动清 → 复用旧文件必须截断
            val h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray(Charsets.US_ASCII))
            h.putInt(0) // 占位, close 回填
            h.put("WAVE".toByteArray(Charsets.US_ASCII))
            h.put("fmt ".toByteArray(Charsets.US_ASCII))
            h.putInt(16)
            h.putShort(1)      // PCM
            h.putShort(1)      // mono
            h.putInt(sampleRate)
            h.putInt(sampleRate * 2) // byte rate
            h.putShort(2)      // block align
            h.putShort(16)     // bits
            h.put("data".toByteArray(Charsets.US_ASCII))
            h.putInt(0) // 占位, close 回填
            raf.write(h.array())
        }

        /** 追加 mono float PCM → PCM16 (与 read() 的 /32768 解码互逆) */
        fun write(samples: FloatArray, count: Int = samples.size) {
            if (count <= 0) return
            val buf = java.nio.ByteBuffer.allocate(count * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until count) {
                buf.putShort((samples[i] * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
            }
            raf.write(buf.array())
            dataBytes += count * 2L
        }

        override fun close() {
            try {
                raf.seek(4)
                writeLeInt((36 + dataBytes).toInt()) // RIFF size
                raf.seek(40)
                writeLeInt(dataBytes.toInt())        // data size
            } finally {
                raf.close()
            }
        }

        private fun writeLeInt(v: Int) {
            raf.write(
                byteArrayOf(
                    (v and 0xFF).toByte(),
                    ((v shr 8) and 0xFF).toByte(),
                    ((v shr 16) and 0xFF).toByte(),
                    ((v shr 24) and 0xFF).toByte(),
                )
            )
        }
    }

    private fun readTag(raf: RandomAccessFile): String {
        val b = ByteArray(4)
        raf.readFully(b)
        return String(b, Charsets.US_ASCII)
    }

    private fun readLeInt(raf: RandomAccessFile): Int {
        val b = ByteArray(4)
        raf.readFully(b)
        return (b[0].toInt() and 0xFF) or
            ((b[1].toInt() and 0xFF) shl 8) or
            ((b[2].toInt() and 0xFF) shl 16) or
            ((b[3].toInt() and 0xFF) shl 24)
    }

    private fun readLeShort(raf: RandomAccessFile): Int {
        val b = ByteArray(2)
        raf.readFully(b)
        return (b[0].toInt() and 0xFF) or ((b[1].toInt() and 0xFF) shl 8)
    }
}
