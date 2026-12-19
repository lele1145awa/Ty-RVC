package com.example.kernelsustyleuikit.engine

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * FeatureCache (round367 逐跳特征复用) 单测: 跨窗位移匹配 / 复用区逐位一致 /
 * 只对新增区提取 / 错位回退 / 引擎接线 E2E。
 * 提取器用【内容寻址】确定性实现 (帧值只依赖其感受野音频) — 缓存语义的合同定义。
 */
class FeatureCacheTest {

    /** 内容寻址确定性特征: 帧值 = 感受野均值派生 (与调用窗口/帧序号无关) */
    private class MeanFeatures : FeatureExtractor {
        val calls = ArrayList<Int>()
        override fun extract(pcm16k: FloatArray): Array<FloatArray> {
            calls.add(pcm16k.size)
            val frames = pcm16k.size / 320
            return Array(frames) { i ->
                val a = i * 320
                var s = 0.0
                for (k in a until a + 320) s += pcm16k[k]
                val m = (s / 320.0).toFloat()
                FloatArray(768) { d -> m * (1 + d % 7) }
            }
        }
    }

    private fun stream(n: Int): FloatArray = FloatArray(n) { i ->
        (0.4 * kotlin.math.sin(2 * Math.PI * (220.0 + 0.001 * i) * i / 16000)).toFloat()
    }

    @Test
    fun matchShiftFindsWindowOverlap() {
        val s = stream(21120)
        val w0 = s.copyOfRange(0, 16000)
        val w1 = s.copyOfRange(5120, 21120)
        assertEquals(5120, FeatureCache.matchShift(w0, w1))
        // 无重叠 (不相干窗) → 0
        val other = stream(40000).copyOfRange(20000, 36000)
        assertEquals(0, FeatureCache.matchShift(w0, other))
    }

    @Test
    fun fillReusesOverlapAndMatchesFullExtraction() {
        val pad = 8000
        val s = stream(21120)
        val w0 = s.copyOfRange(0, 16000)
        val w1 = s.copyOfRange(5120, 21120)
        val ext = MeanFeatures()
        val cache = FeatureCache()
        val p0 = Dsp.reflectPad(w0, pad, pad)
        cache.store(w0, pad, p0.size, ext.extract(p0))
        val p1 = Dsp.reflectPad(w1, pad, pad)

        val out = cache.fill(ext, p1, w1, pad, need50Lo = 25, need50Hi = 75)
        assertNotNull("对齐位移应命中缓存", out)
        // 逐位判据: 需要区 [25,75) 与全量提取完全一致 (内容寻址语义)
        val full1 = ext.extract(p1)
        for (j in 25 until 75) {
            assertArrayEquals("帧 $j 应与全量提取逐位一致", full1[j], out!![j], 0f)
        }
        assertTrue("应有复用帧 (实际 ${cache.reused})", cache.reused > 0)
        assertTrue("实喂应小于全窗 (实际 ${cache.fedSamples})", cache.fedSamples < 32000)
    }

    @Test
    fun fillFallsBackOnUnalignedShift() {
        val pad = 8000
        val s = stream(26000)
        val w0 = s.copyOfRange(0, 16000)
        val w1 = s.copyOfRange(5000, 21000) // 位移 5000 非 320 对齐 → 不可帧复用
        val ext = MeanFeatures()
        val cache = FeatureCache()
        val p0 = Dsp.reflectPad(w0, pad, pad)
        cache.store(w0, pad, p0.size, ext.extract(p0))
        val p1 = Dsp.reflectPad(w1, pad, pad)
        assertNull("非对齐位移应回退", cache.fill(ext, p1, w1, pad, 25, 75))
    }

    /**
     * 引擎接线 E2E: 确定性合成模型 + 内容寻址特征 —
     * 第二跳走缓存的输出尾段与【全新会话单跳全量提取】逐位一致。
     * round419: 缓存现为显式开关 (默认关=质量优先, 见 liveFeatureCacheDefaultsOff);
     * 本测锁【开启形态】的逐位一致 + 节量契约。
     */
    @Test
    fun cachedHopMatchesFreshHopBitExact() {
        val dyn = File("D:/DSH_work/synthetic_rvc_dynamic.onnx")
        assumeTrue("synthetic_rvc_dynamic.onnx not found", dyn.exists())
        val cfg = RvcEngine.Config(
            modelPath = dyn.absolutePath, backend = "cpu", chunkT = 64,
            liveFeatureCache = true,
        )
        val s = stream(21120)
        val w0 = s.copyOfRange(0, 16000)
        val w1 = s.copyOfRange(5120, 21120)

        val extA = MeanFeatures()
        val engineA = RvcEngine(extA)
        val liveA = engineA.openLive(cfg)
        val hop1 = runBlocking { engineA.convertWindow(w0, cfg, liveA, keepTailFrames = 32) }
        val hop2 = runBlocking { engineA.convertWindow(w1, cfg, liveA, keepTailFrames = 32) }
        engineA.closeLive(liveA)

        val extB = MeanFeatures()
        val engineB = RvcEngine(extB)
        val liveB = engineB.openLive(cfg)
        val fresh = runBlocking { engineB.convertWindow(w1, cfg, liveB, keepTailFrames = 32) }
        engineB.closeLive(liveB)

        assertEquals("尾段长度", fresh.audio.size, hop2.audio.size)
        assertArrayEquals("缓存跳尾段应与全量跳逐位一致", fresh.audio, hop2.audio, 0f)
        assertTrue("输出有限", hop1.audio.all { it.isFinite() })
        // 节量证据: 缓存跳的特征实喂显著小于全量跳 (跨跳复用生效)
        val fedCached = extA.calls.drop(1).sum() // 第2跳的全部子提取
        val fedFull = extB.calls.last() // 全新会话单跳 = 全窗
        assertTrue("缓存跳实喂 $fedCached 应 < 全量跳 $fedFull", fedCached < fedFull)
    }

    /** 引擎接线·错位回退: 非 320 对齐窗移 → 每跳全量提取, 输出仍正确 (round419: 显式开缓存) */
    @Test
    fun unalignedHopStillCorrect() {
        val dyn = File("D:/DSH_work/synthetic_rvc_dynamic.onnx")
        assumeTrue("synthetic_rvc_dynamic.onnx not found", dyn.exists())
        val cfg = RvcEngine.Config(
            modelPath = dyn.absolutePath, backend = "cpu", chunkT = 64,
            liveFeatureCache = true,
        )
        val s = stream(26000)
        val w0 = s.copyOfRange(0, 16000)
        val w1 = s.copyOfRange(5000, 21000) // 5000 非对齐
        val extA = MeanFeatures()
        val engineA = RvcEngine(extA)
        val liveA = engineA.openLive(cfg)
        runBlocking { engineA.convertWindow(w0, cfg, liveA, keepTailFrames = 32) }
        val hop2 = runBlocking { engineA.convertWindow(w1, cfg, liveA, keepTailFrames = 32) }
        engineA.closeLive(liveA)
        val extB = MeanFeatures()
        val engineB = RvcEngine(extB)
        val liveB = engineB.openLive(cfg)
        val fresh = runBlocking { engineB.convertWindow(w1, cfg, liveB, keepTailFrames = 32) }
        engineB.closeLive(liveB)
        assertArrayEquals("错位回退输出应与全量一致", fresh.audio, hop2.audio, 0f)
        assertEquals("错位跳应全量提取", extB.calls.last(), extA.calls.drop(1).sum())
    }
}
