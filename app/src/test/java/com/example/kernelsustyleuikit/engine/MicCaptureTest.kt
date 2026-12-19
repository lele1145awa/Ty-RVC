package com.example.kernelsustyleuikit.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * MicCapture 环形缓冲核心 (待办7第①步): 不依赖真机麦克风 —
 * [MicCapture.pushForTest] 与采集线程同路径, [latest] 窗口语义是实时变声取窗的根基:
 * 空/不足/截尾/回绕四种情形的正确性。
 */
class MicCaptureTest {

    @Test
    fun emptyCaptureYieldsEmptyWindow() {
        val mic = MicCapture(sampleRate = 16000, bufferSec = 1f)
        assertEquals(0, mic.latest(0.5f).size)
        assertEquals(0L, mic.collectedSamples)
    }

    @Test
    fun insufficientDataReturnsAllAvailable() {
        val mic = MicCapture(sampleRate = 16000, bufferSec = 1f)
        mic.pushForTest(FloatArray(100) { it.toFloat() })
        val w = mic.latest(1f) // 要16000, 只有100
        assertEquals(100, w.size)
        assertEquals(0f, w[0])
        assertEquals(99f, w[99])
        assertEquals(100L, mic.collectedSamples)
    }

    @Test
    fun windowReturnsTailBeyondCapacity() {
        val mic = MicCapture(sampleRate = 1600, bufferSec = 1f) // capacity=1600
        mic.pushForTest(FloatArray(2000) { it.toFloat() })       // 超容量 → 只留尾部1600
        val w = mic.latest(1f)
        assertEquals(1600, w.size)
        assertEquals(400f, w[0])   // 总2000, 窗1600 → 起点=400 (最旧保留值)
        assertEquals(1999f, w[1599])
        assertEquals(2000L, mic.collectedSamples)
    }

    @Test
    fun wrapAroundKeepsSequenceContiguous() {
        val mic = MicCapture(sampleRate = 100, bufferSec = 1f) // capacity=100
        // 分四段推, 跨回绕边界:90+30(跨界→写到位置19-…)+40
        mic.pushForTest(FloatArray(90) { it.toFloat() })               // 0..89
        mic.pushForTest(FloatArray(30) { (90 + it).toFloat() })        // 90..119 (90-99在尾,100-119绕回头部)
        mic.pushForTest(FloatArray(40) { (120 + it).toFloat() })       // 120..159
        assertEquals(160L, mic.collectedSamples)
        val w = mic.latest(1f) // 100Hz×1s=100样本 → 最近100:60..159
        assertEquals(100, w.size)
        assertEquals(60f, w[0])
        assertEquals(159f, w[99])
        // 连续性: 逐点+1
        for (i in 1 until w.size) assertEquals(w[i - 1] + 1f, w[i])
    }

}
