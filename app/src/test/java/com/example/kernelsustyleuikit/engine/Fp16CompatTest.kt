package com.example.kernelsustyleuikit.engine

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * BYO dtype 宽容性: 社区 fp16 导出常见 (onnxconverter-common float16)。
 * 夹具: D:\DSH_work\contentvec_fp16_fixture.onnx (输出[1,n,768] FLOAT16)
 *       D:\DSH_work\rvc_fp16_fixture.onnx (输出[1,n*480] FLOAT16,5输入RVC契约)
 * 目标: fp16 输出可直接使用; 若 ORT Java API 无法读取 → 必须给出明确错误而非 ClassCastException。
 */
class Fp16CompatTest {

    private fun fixture(name: String): File? = sequenceOf(
        File("D:/DSH_work/$name"),
        File("C:/Users/Administrator/Desktop/Ty_RVC/app/src/experimentalAssets/$name"),
    ).firstOrNull { it.exists() }

    private class FakeFeatures : FeatureExtractor {
        override fun extract(pcm16k: FloatArray): Array<FloatArray> {
            val frames = pcm16k.size / 320
            return Array(frames) { i -> FloatArray(768) { d -> (((i * 31 + d * 17) % 100) - 50) / 250f } }
        }
    }

    @Test
    fun extractorAcceptsFp16Contentvec() {
        val f = fixture("contentvec_fp16_fixture.onnx")
        assumeTrue("fp16 contentvec fixture missing", f != null)
        val ext = HubertOnnxFeatureExtractor(f!!.absolutePath)
        try {
            val feats = ext.extract(FloatArray(16000))
            assertTrue("空输出", feats.isNotEmpty())
            assertTrue("dim=${feats[0].size} 应=768", feats[0].size == 768)
            assertTrue("含非有限值", feats.all { row -> row.all { it.isFinite() } })
        } finally {
            ext.close()
        }
    }

    /**
     * round387 (用户实测): transformers 系导出带 attention_mask (contentvec_768l12_q8)
     * — 提取器声明了就必须喂全1 mask, 否则图内 Shape 节点 ORT_FAIL。
     */
    @Test
    fun extractorAcceptsAttentionMaskContentvec() {
        val f = sequenceOf(
            File("C:/Users/Administrator/Desktop/Ty_RVC/tools/contentvec_768l12_q8.onnx"),
            File("tools/contentvec_768l12_q8.onnx"),
            File("D:/DSH_work/contentvec_768l12_q8.onnx"),
        ).firstOrNull { it.exists() }
        assumeTrue("contentvec_768l12_q8.onnx not found", f != null)
        val ext = HubertOnnxFeatureExtractor(f!!.absolutePath)
        try {
            val pcm = FloatArray(16000) { (0.2 * kotlin.math.sin(2 * Math.PI * 220.0 * it / 16000)).toFloat() }
            val frames = ext.extract(pcm)
            assertTrue("应有帧输出", frames.isNotEmpty())
            org.junit.Assert.assertEquals("特征维度", 768, frames[0].size)
            assertTrue("输出应有限", frames[0].all { it.isFinite() })
        } finally {
            ext.close()
        }
    }

    @Test
    fun engineAcceptsFp16ModelOutput() {
        val f = fixture("rvc_fp16_fixture.onnx")
        assumeTrue("fp16 rvc fixture missing", f != null)
        val srIn = 44100
        val input = FloatArray(srIn * 2) { i -> sin(2.0 * PI * 220.0 * i / srIn).toFloat() }
        val engine = RvcEngine(FakeFeatures())
        val out = runBlocking {
            engine.convert(
                input = input,
                inputRate = srIn,
                cfg = RvcEngine.Config(modelPath = f!!.absolutePath, backend = "cpu", chunkT = 64),
            )
        }
        assertTrue("输出含非有限值", out.audio.all { it.isFinite() })
        val dur = out.audio.size.toDouble() / out.sampleRate
        assertTrue("时长 $dur 应≈2.0s±0.05", abs(dur - 2.0) <= 0.05)
    }
}
