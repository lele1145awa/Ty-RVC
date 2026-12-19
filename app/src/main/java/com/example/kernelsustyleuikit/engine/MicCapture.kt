package com.example.kernelsustyleuikit.engine

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log

/**
 * 实时麦克风采集 (待办7 第①步, 用户295轮指示: 应用内实时变声+保存).
 *
 * 设计:
 *  - 16k 单声道 (与引擎管线采样率一致, 免重采样)
 *  - 单采集线程 → 内部环形缓冲 (默认4s); 转换侧按跳读取最近窗口 [latest]
 *  - [pushForTest] 暴露环形写入核心, 无真机也能单测窗口读取逻辑
 *  - 权限: 调用方(start)必须已获 RECORD_AUDIO — UI层首次使用时请求 (待办6预言的转必要项)
 *
 * 线程模型: 写=采集线程, 读=转换线程; 写指针用 @Volatile + 单写者语义,
 * 读取用 synchronized 快照复制 (窗口=数千样本, 快照开销可忽略)。
 */
class MicCapture(
    private val sampleRate: Int = 16000,
    private val bufferSec: Float = 4f,
) {
    private val capacity = (sampleRate * bufferSec).toInt()
    private val ring = FloatArray(capacity)

    /** 单写者(采集线程)写位置; 读方以 synchronized 快照 */
    @Volatile
    private var writeCount = 0L // 累计写入总数 (环内位置 = writeCount % capacity)

    @Volatile
    var isRecording = false
        private set

    private var record: AudioRecord? = null
    private var thread: Thread? = null

    val collectedSamples: Long
        get() = writeCount

    /**
     * 启动采集。返回 false = AudioRecord 初始化失败 (无权限/设备占用)。
     * 调用前置: RECORD_AUDIO 已授予 (UI首次使用时经 SAF式权限请求)。
     */
    fun start(): Boolean {
        if (isRecording) return true
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_FLOAT,
        )
        if (minBuf <= 0) {
            Log.e("TyRVC/Mic", "getMinBufferSize 不支持: rate=$sampleRate")
            return false
        }
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_FLOAT,
                maxOf(minBuf * 2, sampleRate), // ≥1s 缓冲, float PCM
            )
        } catch (e: Throwable) {
            Log.e("TyRVC/Mic", "AudioRecord 构造失败", e)
            return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            Log.e("TyRVC/Mic", "AudioRecord 未初始化 (state=${rec.state})")
            rec.release()
            return false
        }
        record = rec
        isRecording = true
        thread = Thread({
            val buf = FloatArray(1024) // ~64ms/块
            try {
                rec.startRecording()
                while (isRecording) {
                    val n = rec.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING)
                    if (n > 0) push(buf, n)
                    else if (n < 0) {
                        Log.w("TyRVC/Mic", "read 错误码 $n, 停止采集")
                        break
                    }
                }
            } catch (t: Throwable) {
                Log.e("TyRVC/Mic", "采集线程异常", t)
            } finally {
                isRecording = false
                runCatching { rec.stop() }
                runCatching { rec.release() }
            }
        }, "mic-capture").also { it.start() }
        return true
    }

    fun stop() {
        isRecording = false
        thread?.join(500)
        thread = null
        record = null
    }

    /** 环形写入核心 (采集线程调用; 测试也走此路径) */
    private fun push(src: FloatArray, n: Int) {
        synchronized(ring) {
            var w = (writeCount % capacity).toInt()
            for (i in 0 until n) {
                ring[w] = src[i]
                w++
                if (w == capacity) w = 0
            }
            writeCount += n
        }
    }

    /** 测试注入: 直接推样本 (等价于采集线程写入) */
    fun pushForTest(samples: FloatArray) = push(samples, samples.size)

    /**
     * 取最近 windowSec 秒的样本 (不足则返回已有的全部)。
     * 返回新数组 (快照), 调用方可随意持有。
     */
    fun latest(windowSec: Float): FloatArray {
        val want = (sampleRate * windowSec).toInt().coerceIn(1, capacity)
        synchronized(ring) {
            val total = writeCount
            val avail = minOf(total, capacity.toLong()).toInt()
            if (avail == 0) return FloatArray(0)
            val take = minOf(want, avail)
            val startIdx = ((total - take) % capacity).toInt()
            val out = FloatArray(take)
            var r = startIdx
            for (i in 0 until take) {
                out[i] = ring[r]
                r++
                if (r == capacity) r = 0
            }
            return out
        }
    }
}
