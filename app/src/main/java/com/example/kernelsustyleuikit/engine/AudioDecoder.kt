package com.example.kernelsustyleuikit.engine

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 输入音频解码 → 单声道 Float PCM:
 *  - WAV (RIFF) 直读 (WavIo, 支持 PCM16 / Float32)
 *  - 其它压缩格式 (mp3/aac/flac/ogg/m4a...) 走系统 MediaExtractor + MediaCodec
 * 输出统一为 [-1,1] 浮点 (16bit 按 /32768 归一)。
 */
object AudioDecoder {

    class DecodeException(message: String) : Exception(message)

    fun decode(path: String): Pcm {
        if (isRiff(path)) {
            try {
                return WavIo.read(path)
            } catch (_: WavIo.WavException) {
                // 怪编码/位深 (A-law、float64等) → 交给 MediaCodec 试, 失败则由其抛错
            }
        }
        return decodeWithMediaCodec(path)
    }

    private fun isRiff(path: String): Boolean = try {
        java.io.RandomAccessFile(path, "r").use { raf ->
            val b = ByteArray(4)
            raf.readFully(b)
            String(b, Charsets.US_ASCII) == "RIFF"
        }
    } catch (_: Throwable) {
        false
    }

    private fun decodeWithMediaCodec(path: String): Pcm {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(path)
            var trackIndex = -1
            var mime: String? = null
            for (i in 0 until extractor.trackCount) {
                val m = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)
                if (m != null && m.startsWith("audio/")) {
                    trackIndex = i
                    mime = m
                    break
                }
            }
            if (trackIndex < 0 || mime == null) throw DecodeException("文件中没有音频轨道")
            extractor.selectTrack(trackIndex)
            val trackFormat = extractor.getTrackFormat(trackIndex)
            // 部分容器的 track format 不带声道/采样率 → 置0, 由解码器 OUTPUT_FORMAT_CHANGED 纠正
            val channels0 = try { trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT) } catch (_: Throwable) { 0 }
            val sampleRate0 = try { trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE) } catch (_: Throwable) { 0 }

            val codec = MediaCodec.createDecoderByType(mime)
            try {
                codec.configure(trackFormat, null, null, 0)
                codec.start()

                var channels = channels0
                var sampleRate = sampleRate0
                var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
                try {
                    pcmEncoding = trackFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                } catch (_: Throwable) {
                    // 未声明则按 16bit
                }

                val raw = ByteArrayOutputStream()
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                while (!outputDone) {
                    if (!inputDone) {
                        val inIndex = codec.dequeueInputBuffer(10_000)
                        if (inIndex >= 0) {
                            val inBuf = codec.getInputBuffer(inIndex)
                                ?: throw DecodeException("解码器输入缓冲不可用")
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIndex, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outIndex = codec.dequeueOutputBuffer(info, 10_000)
                    when {
                        outIndex >= 0 -> {
                            val outBuf = codec.getOutputBuffer(outIndex)
                                ?: throw DecodeException("解码器输出缓冲不可用")
                            if (info.size > 0) {
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                val tmp = ByteArray(info.size)
                                outBuf.get(tmp)
                                raw.write(tmp)
                            }
                            codec.releaseOutputBuffer(outIndex, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val f = codec.outputFormat
                            channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            try {
                                pcmEncoding = f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                            } catch (_: Throwable) {
                            }
                        }
                    }
                }
                if (sampleRate <= 0) throw DecodeException("无法确定采样率")
                val samples = toMonoFloats(raw.toByteArray(), channels.coerceAtLeast(1), pcmEncoding)
                if (samples.isEmpty()) throw DecodeException("解码结果为空")
                return Pcm(samples, sampleRate)
            } finally {
                try {
                    codec.stop()
                } catch (_: Throwable) {
                }
                codec.release()
            }
        } finally {
            extractor.release()
        }
    }

    /** PCM 字节 → 单声道 Float (Android 音频字节序为 little-endian) */
    private fun toMonoFloats(bytes: ByteArray, channels: Int, encoding: Int): FloatArray {
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
            val frames = (bytes.size / 4) / channels
            val out = FloatArray(frames)
            for (f in 0 until frames) {
                var acc = 0f
                for (c in 0 until channels) acc += bb.getFloat()
                out[f] = acc / channels
            }
            out
        } else {
            val frames = (bytes.size / 2) / channels
            val out = FloatArray(frames)
            for (f in 0 until frames) {
                var acc = 0
                for (c in 0 until channels) acc += bb.getShort().toInt()
                out[f] = acc / (channels * 32768f)
            }
            out
        }
    }
}
