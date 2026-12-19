package com.example.kernelsustyleuikit.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * 模型导入校验 (ModelValidator — 从 ModelRepository 抽出的纯JVM核心) 单测。
 * 夹具: rvc_whole.onnx (INT32整数输入→退避路径), rvc_fp16_fixture.onnx (INT64),
 *       synthetic_rvc_dynamic.onnx (动态), contentvec_fp16_fixture.onnx (错误输入集→拒收)。
 */
class ModelValidatorTest {

    private fun fixture(name: String): File? = sequenceOf(
        File("D:/DSH_work/$name"),
        File("src/experimentalAssets/$name"),
        File("C:/Users/Administrator/Desktop/Ty_RVC/app/src/experimentalAssets/$name"),
        File("src/main/assets/$name"),
        File("C:/Users/Administrator/Desktop/Ty_RVC/app/src/main/assets/$name"),
    ).firstOrNull { it.exists() }

    private fun stage(s: String) { /* 校验阶段文案不阻断测试 */ }

    @Test
    fun acceptsSplitCoreWithPairedSin() {
        // round350: 拆分主模型 (标准四件+边界张量) + 显式正弦模块 → 链式 dummy 通过
        val core = fixture("rvc_core.onnx")
        val sin = fixture("rvc_sin.onnx")
        assumeTrue("拆分实验模型缺失", core != null && sin != null)
        val v = ModelValidator.validate(core!!.absolutePath, ::stage, sinPath = sin!!.absolutePath)
        assertTrue("采样率 ${v.sampleRate} 应 48000", v.sampleRate == 48000)
        assertTrue("输入应5件", v.inputNames.size == 5)
    }

    @Test
    fun rejectsSplitCoreWithoutSin() {
        val core = fixture("rvc_core.onnx")
        assumeTrue("拆分实验模型缺失", core != null)
        val ex = runCatching {
            ModelValidator.validate(core!!.absolutePath, ::stage)
        }.exceptionOrNull()
        assertTrue("缺配对应报错", ex is ModelValidator.ValidationException)
        assertTrue("应提示配对正弦模块: ${ex!!.message}", ex.message!!.contains("正弦"))
    }

    @Test
    fun acceptsStandardInt32RvcModel() {
        val f = fixture("rvc_whole.onnx")
        assumeTrue("rvc_whole.onnx missing", f != null)
        val v = ModelValidator.validate(f!!.absolutePath, ::stage)
        assertEquals("采样率应由 perFrame(480)×100 反推", 48000, v.sampleRate)
        assertEquals(ModelValidator.EXPECTED_INPUTS, v.inputNames.toSet())
        assertTrue("应有输出", v.outputNames.isNotEmpty())
    }

    @Test
    fun acceptsInt64Fixture() {
        val f = fixture("rvc_fp16_fixture.onnx")
        assumeTrue("rvc_fp16_fixture missing", f != null)
        // INT64 输入 → 首次试跑即成功 (与 rvc_whole 的 INT32 退避路径互补)
        val v = ModelValidator.validate(f!!.absolutePath, ::stage)
        assertEquals(48000, v.sampleRate)
    }

    @Test
    fun acceptsDynamicSyntheticModel() {
        val f = fixture("synthetic_rvc_dynamic.onnx")
        assumeTrue("synthetic_rvc_dynamic missing", f != null)
        val v = ModelValidator.validate(f!!.absolutePath, ::stage)
        assertEquals(48000, v.sampleRate)
    }

    @Test
    fun rejectsModelWithWrongInputs() {
        val f = fixture("contentvec_fp16_fixture.onnx")
        assumeTrue("contentvec fixture missing", f != null)
        var msg = ""
        try {
            ModelValidator.validate(f!!.absolutePath, ::stage)
        } catch (e: ModelValidator.ValidationException) {
            msg = e.message ?: ""
        }
        assertTrue("应抛 ValidationException, 实际 msg='$msg'", msg.contains("输入不兼容"))
        assertTrue("应列出缺失输入 (msg=$msg)", msg.contains("缺少"))
    }

    @Test
    fun rejectsGarbageFile() {
        val tmp = File.createTempFile("garbage", ".onnx")
        try {
            tmp.writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
            var msg = ""
            try {
                ModelValidator.validate(tmp.absolutePath, ::stage)
            } catch (e: ModelValidator.ValidationException) {
                msg = e.message ?: ""
            }
            assertTrue("应抛 ValidationException, 实际='$msg'", msg.contains("模型校验失败"))
            // round319: 非ONNX(如.pth改名)必须给人话提示 — 服务器实测bytes/zip/pickle头均报
            // INVALID_PROTOBUF/Protobuf parsing failed, 条件确定可断言
            assertTrue("应含ONNX格式人话提示 (msg=$msg)", msg.contains("这不是有效的ONNX"))
        } finally {
            tmp.delete()
        }
    }

    // ==== round423: 量化图检测 (Q/DQ 签名扫描) — q8 内容模型颤音警示的数据源 ====

    /** 合成字节: 含 QuantizeLinear 签名 → true; 跨块边界截断的签名也必须命中 (1MB 块+16B 重叠) */
    @Test
    fun quantizedGraphSignatureDetected() {
        val tmp = File.createTempFile("qdet", ".onnx")
        try {
            val filler = ByteArray(1 shl 20) { 0x55 }
            tmp.writeBytes(filler + "xxDequantizeLinear_yy".toByteArray() + filler)
            assertTrue("跨块 Q/DQ 签名应命中", ModelValidator.isQuantizedGraph(tmp.absolutePath))
            tmp.writeBytes(filler + "clean_graph_node_names".toByteArray())
            assertTrue("无签名图应为 false", !ModelValidator.isQuantizedGraph(tmp.absolutePath))
        } finally {
            tmp.delete()
        }
    }

    /** 真夹具: q8 contentvec 必须命中 (857 Q/DQ 节点), 全精度/非量化图不命中 */
    @Test
    fun quantizedContentvecFixtureDetected() {
        val q8 = File("C:/Users/Administrator/Desktop/Ty_RVC/tools/Models/contentvec_768l12_q8.onnx")
        assumeTrue("q8 contentvec 缺失", q8.exists())
        assertTrue("q8 contentvec 应检出量化图", ModelValidator.isQuantizedGraph(q8.absolutePath))
        val full = File("C:/Users/Administrator/Desktop/Ty_RVC/tools/Models/contentvec_768l12.onnx")
        assumeTrue("全精度 contentvec 缺失", full.exists())
        assertTrue("全精度 contentvec 不应误报", !ModelValidator.isQuantizedGraph(full.absolutePath))
    }
}
