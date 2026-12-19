package com.example.kernelsustyleuikit.engine.pthkit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * round433 z 采样噪声系数定点改写 (沙音杠杆): 0.66666f 标量常量 → 档位值。
 * 语义: 命中数恰为 1 才改 (宁不改不改错); 同值/零命中/双命中 → 原数组返回。
 */
class ZNoisePatchTest {

    private fun refBytes(): ByteArray = ByteBuffer.allocate(4)
        .order(ByteOrder.LITTLE_ENDIAN)
        .putInt(java.lang.Float.floatToRawIntBits(0.66666f))
        .array()

    private fun f32At(a: ByteArray, at: Int): Float =
        ByteBuffer.wrap(a, at, 4).order(ByteOrder.LITTLE_ENDIAN).float

    @Test
    fun singleHitPatched() {
        val head = ByteArray(64) { 1 }
        val tail = ByteArray(32) { 2 }
        val tpl = head + refBytes() + tail
        val out = PthImport.patchZNoise(tpl, 0f)
        assertEquals(0f, f32At(out, 64), 0f) // 命中处改写为 0
        for (i in 0 until 64) assertEquals("head[$i]", 1.toByte(), out[i]) // 前文不动
        for (i in 68 until out.size) assertEquals("tail[$i]", 2.toByte(), out[i]) // 后文不动
    }

    @Test
    fun halfValuePatched() {
        val tpl = ByteArray(8) + refBytes() + ByteArray(8)
        val out = PthImport.patchZNoise(tpl, 0.33333f)
        assertEquals(0.33333f, f32At(out, 8), 0f)
    }

    @Test
    fun zeroHitReturnsSame() {
        val tpl = ByteArray(32) { 3 }
        assertTrue(PthImport.patchZNoise(tpl, 0f) === tpl)
    }

    @Test
    fun doubleHitReturnsSame() {
        val tpl = refBytes() + ByteArray(8) + refBytes()
        assertTrue(PthImport.patchZNoise(tpl, 0f) === tpl) // 宁不改不改错
    }

    @Test
    fun refValueIsNoop() {
        val tpl = refBytes() + ByteArray(8)
        assertTrue(PthImport.patchZNoise(tpl, 0.66666f) === tpl)
    }
}
