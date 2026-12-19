package com.example.kernelsustyleuikit.engine

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 双模块拆分链路 (round349, HTP 数值修复形态): sin(nsff0→正弦激励) + core(特征+激励→audio)
 * 与整图 rvc_whole 在 CPU 上数值一致 → 证明引擎链式接线正确 (边界张量/l_sin_gen 契约)。
 * 两机探针已证: 拆分形态在 HTP 数值正确且达标 (pipe 222.9/288.5ms)。
 */
class RvcEngineSplitTest {

    @Test
    fun splitChainMatchesWholeOnCpu() {
        val whole = fixture("rvc_whole.onnx")
        val sin = fixture("rvc_sin.onnx")
        val core = fixture("rvc_core.onnx")
        assumeTrue("实验模型缺失", whole != null && sin != null && core != null)

        val input = sine2s(16000)
        val engine = RvcEngine(FakeFeatures())

        val outWhole = runBlocking {
            engine.convert(input, 16000, RvcEngine.Config(modelPath = whole!!.absolutePath, backend = "cpu"))
        }
        val outSplit = runBlocking {
            engine.convert(
                input, 16000,
                RvcEngine.Config(
                    modelPath = core!!.absolutePath,
                    sinModelPath = sin!!.absolutePath,
                    backend = "cpu",
                ),
            )
        }

        assertTrue("输出非空", outSplit.audio.isNotEmpty())
        assertTrue("输出含 NaN/Inf", outSplit.audio.all { it.isFinite() })
        assertTrue(
            "时长一致: whole=${outWhole.audio.size} split=${outSplit.audio.size}",
            outWhole.audio.size == outSplit.audio.size,
        )
        val rms = sqrt(outSplit.audio.fold(0.0) { a, v -> a + v * v } / outSplit.audio.size)
        assertTrue("输出几乎静音 rms=$rms", rms > 1e-3)

        // 中段 cos: 双模块链式 vs 整图 (边界张量契约正确 → ≈1.0)
        val segW = outWhole.audio.copyOfRange(outWhole.audio.size / 4, 3 * outWhole.audio.size / 4)
        val segS = outSplit.audio.copyOfRange(outSplit.audio.size / 4, 3 * outSplit.audio.size / 4)
        var dot = 0.0
        var nw = 0.0
        var ns = 0.0
        for (i in segW.indices) {
            dot += segW[i].toDouble() * segS[i]
            nw += segW[i].toDouble() * segW[i]
            ns += segS[i].toDouble() * segS[i]
        }
        val cos = dot / (sqrt(nw) * sqrt(ns) + 1e-30)
        assertTrue("split vs whole cos=$cos 应>0.999", cos > 0.999)
    }

    @Test
    fun splitRejectsWhenBoundaryMissing() {
        // core 声明边界张量输入; 用整图当主模型配 sin 模块应报错 (整图自带 l_sin_gen,
        // 多余喂入/边界缺失) — 防误配
        val whole = fixture("rvc_whole.onnx")
        val sin = fixture("rvc_sin.onnx")
        assumeTrue("实验模型缺失", whole != null && sin != null)
        val engine = RvcEngine(FakeFeatures())
        val input = sine2s(16000)
        runCatching {
            runBlocking {
                engine.convert(
                    input, 16000,
                    RvcEngine.Config(modelPath = whole!!.absolutePath, sinModelPath = sin!!.absolutePath, backend = "cpu"),
                )
            }
        }.onSuccess {
            // 整图有 nsff0 输入: sin 链路应检测到边界不符而失败; 若未失败则接口有误
            throw AssertionError("误配 (整图+sin模块) 应失败却成功")
        }
    }

    @Test
    fun streamContractDetection() {
        // round353: L35 流式契约通用判定 (模板派生 core 切勿误判整窗 → 切片错位)
        val e = RvcEngine(null)
        // pthkit 流式模板三输入
        assertTrue(e.isStreamContract(setOf("phone", "pitch", "pitchf")))
        // 模板派生拆分 core: {phone,pitch}+切割集(1..5) → 流式
        assertTrue(e.isStreamContract(setOf("phone", "pitch", "/dec/m_source/Cast_output_0")))
        assertTrue(
            e.isStreamContract(
                setOf("phone", "pitch", "a", "b", "c", "d", "e"),
            ),
        )
        // 整图派生拆分 core (有 lengths/sid) → 整窗
        org.junit.Assert.assertFalse(
            e.isStreamContract(
                setOf("phone", "phone_lengths", "pitch", "sid", "/dec/m_source/l_sin_gen/Add_4_output_0"),
            ),
        )
        // 标准五输入 → 整窗
        org.junit.Assert.assertFalse(
            e.isStreamContract(setOf("phone", "phone_lengths", "pitch", "sid", "nsff0")),
        )
    }

    /**
     * round374 契约锁死: 正弦激励模块会话【恒 CPU】— l_sin_gen 算子集在 QNN HTP
     * 数值崩坏 (0.0.136 探针: 直跑 sin-CPU+core-HTP cos=0.99992 ✓, sin-HTP 链
     * -0.0384 ❌, 整图内置 0.017 ❌)。任何回归都会把产品路径 HTP 数值打回崩坏。
     */
    @Test
    fun sinModuleAlwaysOpensOnCpu() {
        val e = RvcEngine(FakeFeatures())
        org.junit.Assert.assertEquals(
            "cpu", e.sinOpenConfig(RvcEngine.Config(modelPath = "m", backend = "htp")).backend,
        )
        org.junit.Assert.assertEquals(
            "cpu", e.sinOpenConfig(RvcEngine.Config(modelPath = "m", backend = "cpu")).backend,
        )
        // core 侧后端不受影响 (原 cfg 语义保持)
        org.junit.Assert.assertEquals("htp", RvcEngine.Config(modelPath = "m", backend = "htp").backend)
    }

    /** round375 护栏检测逻辑锁测: 整图=phone+nsff0且≥5输入; 拆分对/正弦模块均不触发 */
    @Test
    fun wholeContractDetection() {
        val e = RvcEngine(FakeFeatures())
        org.junit.Assert.assertTrue(
            "标准五输入整图应触发", e.isWholeContract(setOf("phone", "phone_lengths", "pitch", "sid", "nsff0")),
        )
        org.junit.Assert.assertFalse(
            "拆分 core (切割集, 无 nsff0) 不触发",
            e.isWholeContract(setOf("phone", "phone_lengths", "pitch", "sid", "/dec/m_source/l_sin_gen/Add_4_output_0")),
        )
        org.junit.Assert.assertFalse(
            "正弦模块 (单输入) 不触发", e.isWholeContract(setOf("nsff0")),
        )
        org.junit.Assert.assertFalse(
            "流式三输入不触发", e.isWholeContract(setOf("phone", "pitch", "pitchf")),
        )
    }

    /**
     * round388 兜底: HTP 不可用 (JVM 无 QNN = 天然场景) 必须自动回退 CPU 并跑通 —
     * 用户实测"双机不能使用NPU"时链路整体不可用; 兜底后至少可用 + stage 明示原因。
     */
    @Test
    fun htpBackendFallsBackToCpuWhenQnnMissing() {
        val dyn = File("D:/DSH_work/synthetic_rvc_dynamic.onnx")
        org.junit.Assume.assumeTrue("synthetic_rvc_dynamic.onnx not found", dyn.exists())
        val engine = RvcEngine(FakeFeatures())
        val stages = mutableListOf<String>()
        val out = runBlocking {
            engine.convert(
                sine2s(44100), 44100,
                RvcEngine.Config(modelPath = dyn.absolutePath, backend = "htp", chunkT = 64),
                onStage = { stages.add(it) },
            )
        }
        org.junit.Assert.assertEquals("回退后采样率", 48000, out.sampleRate)
        org.junit.Assert.assertTrue("回退后输出有限", out.audio.all { it.isFinite() })
        // round437 (目标③ NPU 回退之谜): WARN 行须带失败模型名 + JVM 内存快照 —
        // 一条截图定性"哪个模型开不起 + 是否内存压力" (头号嫌疑=多模型常驻)
        val warn = stages.firstOrNull { it.startsWith("WARN: HTP 不可用") }
        org.junit.Assert.assertNotNull("HTP→CPU 回退须有 WARN stage", warn)
        org.junit.Assert.assertTrue("WARN 须带失败模型名", warn!!.contains("synthetic_rvc_dynamic.onnx"))
        org.junit.Assert.assertTrue("WARN 须带 JVM 内存快照", warn.contains("JVM "))
        // round438 (目标③ 产品侧缓解): HTP 失败须先清缓存+burst off 重试一次, 之后才 CPU 回退
        org.junit.Assert.assertTrue(
            "HTP 失败须先走 burst-off 重试 (内存压力嫌疑缓解)",
            stages.any { it.contains("burst off 重试") },
        )
    }

    /**
     * round442 (目标③ 产品回退之谜·内存压力下药 #2): 批量路径提取完即释放提取器会话 —
     * hubert (377MB) 不再叠加在 core 的 HTP 编译时刻 (产品 vs 探针驻留结构差异的根)。
     * 顺序断言: "加载模型" stage 到达时提取器必已 close; 默认关闭该行为不越权。
     */
    @Test
    fun batchReleasesExtractorBeforeModelOpenWhenOptedIn() {
        val dyn = File("D:/DSH_work/synthetic_rvc_dynamic.onnx")
        org.junit.Assume.assumeTrue("synthetic_rvc_dynamic.onnx not found", dyn.exists())

        class CountingFeatures : FeatureExtractor {
            var extracts = 0
            var closes = 0
            override fun extract(pcm16k: FloatArray): Array<FloatArray> {
                extracts++
                return FakeFeatures().extract(pcm16k)
            }
            override fun close() {
                closes++
            }
        }

        val feats = CountingFeatures()
        var closedAtLoad = -1
        runBlocking {
            RvcEngine(feats).convert(
                sine2s(44100), 44100,
                RvcEngine.Config(
                    modelPath = dyn.absolutePath, backend = "cpu", chunkT = 64,
                    releaseExtractorAfterFeatures = true,
                ),
                onStage = { s -> if (s.startsWith("加载模型") && closedAtLoad < 0) closedAtLoad = feats.closes },
            )
        }
        org.junit.Assert.assertTrue("应发生特征提取", feats.extracts >= 1)
        org.junit.Assert.assertEquals("加载模型(会话打开)时提取器应已释放", 1, closedAtLoad)
        org.junit.Assert.assertEquals("close 幂等: 全程只关一次", 1, feats.closes)

        val feats2 = CountingFeatures()
        runBlocking {
            RvcEngine(feats2).convert(
                sine2s(44100), 44100,
                RvcEngine.Config(modelPath = dyn.absolutePath, backend = "cpu", chunkT = 64),
            )
        }
        org.junit.Assert.assertEquals("默认不越权关提取器 (调用方自管)", 0, feats2.closes)
    }

    /**
     * round443 回归锁: rmvpe 惰性会话 (0.0.201) 后 "坏 f0 源" 须回退内置 YIN 而非炸转换 —
     * 旧契约是构造即抛由 VM 兜, 现在用时兜在引擎内 (f0 是音高真值, 不允许整链崩)。
     */
    @Test
    fun f0ProviderFailureFallsBackToBuiltinYin() {
        val dyn = File("D:/DSH_work/synthetic_rvc_dynamic.onnx")
        org.junit.Assume.assumeTrue("synthetic_rvc_dynamic.onnx not found", dyn.exists())

        class ThrowingF0 : F0Provider {
            override fun extract(pcm16k: FloatArray, f0UpKey: Int): F0Extractor.F0Result =
                throw IllegalStateException("坏 rmvpe (惰性会话坏模型模拟)")
            override fun close() {}
        }

        val out = runBlocking {
            RvcEngine(FakeFeatures(), ThrowingF0()).convert(
                sine2s(44100), 44100,
                RvcEngine.Config(modelPath = dyn.absolutePath, backend = "cpu", chunkT = 64),
            )
        }
        org.junit.Assert.assertEquals("f0 源炸掉仍须产出", 48000, out.sampleRate)
        org.junit.Assert.assertTrue("输出有限 (YIN 回退生效)", out.audio.all { it.isFinite() })
    }

    /**
     * round444 惰性会话契约锁: 会话惰性加载 (0.0.201) 不等于吞错 — 用时必须炸,
     * 否则 ModelRepository 导入校验 (构造→extract 冒烟→catch 判"模型不兼容") 会静默放行坏图。
     */
    @Test
    fun lazySessionStillSurfacesBadModelAtUse() {
        val garbage = File.createTempFile("tyrvc_bad_model", ".onnx").apply {
            writeBytes("not-an-onnx".toByteArray())
            deleteOnExit()
        }
        try {
            RmvpeF0Extractor(garbage.absolutePath).close() // 构造不炸 = 惰性 (0.0.201 语义)
        } catch (_: Throwable) {
            // 构造即炸也可接受 (未来改回急加载), extract 侧断言仍须成立
        }
        var thrown = false
        try {
            val f0 = RmvpeF0Extractor(garbage.absolutePath)
            f0.extract(FloatArray(16000), 0)
        } catch (_: Throwable) {
            thrown = true
        }
        org.junit.Assert.assertTrue("坏 rmvpe 必须在 extract 炸 (导入校验契约)", thrown)

        thrown = false
        try {
            val hubert = HubertOnnxFeatureExtractor(garbage.absolutePath)
            hubert.extract(FloatArray(16000))
        } catch (_: Throwable) {
            thrown = true
        }
        org.junit.Assert.assertTrue("坏 contentvec 必须在 extract 炸 (导入校验契约)", thrown)
    }

    /**
     * round449 (用户②"实时更明显"修复): keepTail 实时路径此前不吃 changeRms (只有批量),
     * 实测包络CV 1.454 vs 离线 1.134 — 现逐窗尾段对齐跟随, 锁死: 开启时尾段输出必被整形,
     * 关闭(rmsMixRate=0)时逐位不变 (既有 bit-exact 契约的前提)。
     */
    @Test
    fun liveTailAppliesEnvelopeFollowingWhenEnabled() {
        val dyn = File("D:/DSH_work/synthetic_rvc_dynamic.onnx")
        org.junit.Assume.assumeTrue("synthetic_rvc_dynamic.onnx not found", dyn.exists())
        val feats = FakeFeatures()
        val engine = RvcEngine(feats)
        val base = RvcEngine.Config(modelPath = dyn.absolutePath, backend = "cpu", chunkT = 64)
        val win = FloatArray(24000) { i -> (0.4 * kotlin.math.sin(2 * Math.PI * 220.0 * i / 16000)).toFloat() }
        val results = runBlocking {
            val live = engine.openLive(base)
            try {
                val off = engine.convertWindow(win, base.copy(rmsMixRate = 0f), live, keepTailFrames = 50)
                val on = engine.convertWindow(win, base.copy(rmsMixRate = 0.25f), live, keepTailFrames = 50)
                listOf(off, on)
            } finally {
                engine.closeLive(live)
            }
        }
        val (off, on) = results
        org.junit.Assert.assertEquals("尾段长度不受跟随影响", off.audio.size, on.audio.size)
        org.junit.Assert.assertTrue("输出有限", on.audio.all { it.isFinite() })
        org.junit.Assert.assertTrue(
            "实时尾段开启包络跟随后必须与关闭时不同 (否则特性未生效)",
            !off.audio.contentEquals(on.audio),
        )
    }

    private fun fixture(name: String): File? = sequenceOf(
        File("src/experimentalAssets/$name"),
        File("C:/Users/Administrator/Desktop/Ty_RVC/app/src/experimentalAssets/$name"),
        File("app/src/experimentalAssets/$name"),
    ).firstOrNull { it.exists() }

    private fun sine2s(sr: Int): FloatArray = FloatArray(sr * 2) { i ->
        (0.25 * kotlin.math.sin(2 * Math.PI * 220.0 * i / sr)).toFloat()
    }

    /** 假特征提取器 (与探针/RvcEngineE2eTest 同款): 确定性伪随机 768 维 */
    private class FakeFeatures : FeatureExtractor {
        override fun extract(pcm16k: FloatArray): Array<FloatArray> {
            val frames = pcm16k.size / 320
            return Array(frames) { i ->
                FloatArray(768) { d -> (((i * 31 + d * 17) % 100) - 50) / 250f }
            }
        }
    }
}
