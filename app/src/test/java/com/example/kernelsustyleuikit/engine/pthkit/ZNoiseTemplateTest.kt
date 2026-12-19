package com.example.kernelsustyleuikit.engine.pthkit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

/**
 * round433 契约: patchZNoise 必须在【真实模板】(pthkit.zip 的 v2_48k_L35_f32/qdq_core.onnx)
 * 上命中恰一处 0.66666f — 命中数≠1 会静默不改 (宁不改不改错), 沙音档位将无声失效。
 * 本测试锁真实模板字节, 模板换版/常量变动即红。
 */
class ZNoiseTemplateTest {

    private fun templateBytes(zip: File, name: String): ByteArray? {
        ZipFile(zip).use { z ->
            val e = z.getEntry(name) ?: return null
            return z.getInputStream(e).use { it.readBytes() }
        }
    }

    private fun countRef(tpl: ByteArray): Int {
        val needle = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(java.lang.Float.floatToRawIntBits(0.66666f)).array()
        var c = 0
        var i = 0
        while (i <= tpl.size - 4) {
            if (tpl[i] == needle[0] && tpl[i + 1] == needle[1] &&
                tpl[i + 2] == needle[2] && tpl[i + 3] == needle[3]
            ) c++
            i++
        }
        return c
    }

    @Test
    fun realTemplatesHaveExactlyOneRefConstant() {
        val zip = File("C:/Users/Administrator/Desktop/Ty_RVC/app/src/main/assets/pthkit.zip")
        assumeTrue("pthkit.zip missing", zip.exists())
        // round435: 全部核心模板 (v1/v2 × 32/40/48k × L35/L55 × f32/qdq = 24 件) 逐一锁
        val names = ZipFile(zip).use { z ->
            z.entries().asSequence().map { it.name }
                .filter { it.endsWith("_f32_core.onnx") || it.endsWith("_qdq_core.onnx") }
                .sorted().toList()
        }
        assertTrue("kit 内核心模板数异常: ${names.size}", names.size >= 24)
        for (name in names) {
            val tpl = templateBytes(zip, name)
            assumeTrue("$name missing in kit", tpl != null)
            assertEquals("$name: 0.66666f 常量命中数", 1, countRef(tpl!!))
        }
    }

    @Test
    fun realTemplatePatchTakesEffect() {
        val zip = File("C:/Users/Administrator/Desktop/Ty_RVC/app/src/main/assets/pthkit.zip")
        assumeTrue("pthkit.zip missing", zip.exists())
        val tpl = templateBytes(zip, "v2_48k_L35_f32_core.onnx")
        assumeTrue("template missing", tpl != null)
        val out = PthImport.patchZNoise(tpl!!, 0f)
        assertTrue("patch 未生效 (返回原数组=命中数≠1)", out !== tpl)
        // 改写处读回 0f
        var hit = -1
        for (i in 0 until out.size - 3) {
            val v = ByteBuffer.wrap(out, i, 4).order(ByteOrder.LITTLE_ENDIAN).float
            if (v == 0f && i > 0) { hit = i; break }
        }
        assertTrue("未找到改写点", hit > 0)
        // 逐字节: 除 4 字节外全等
        var diffs = 0
        for (i in out.indices) if (out[i] != tpl[i]) diffs++
        assertEquals("应恰有 4 字节不同", 4, diffs)
    }
}
