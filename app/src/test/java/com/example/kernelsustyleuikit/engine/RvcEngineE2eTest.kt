package com.example.kernelsustyleuikit.engine

import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * PC 端引擎端到端 (JVM 版 ORT): 真实 rvc_whole + 真实 contentvec + 合成220Hz正弦输入。
 * 与 D:\DSH_work\e2e_pc_check.py 互补 —— 这里直接运行**将要发布的 Kotlin 引擎代码**,
 * 覆盖: 重采样/高通/f0/内容特征/静态长度自适应分块/去pad/输出采样率 全链路。
 * 模型缺失时按 JUnit Assume 跳过。
 */
class RvcEngineE2eTest {

    @Test
    fun engineE2e_static256_model_produces_correct_audio() {
        val model = rvcModel()
        assumeTrue("rvc_whole.onnx not found", model != null)
        val contentvec = File("D:/DSH_work/contentvec_v2.onnx")
        assumeTrue("contentvec_v2.onnx not found", contentvec.exists())

        val srIn = 44100
        val input = sine2s(srIn)

        val engine = RvcEngine(HubertOnnxFeatureExtractor(contentvec.absolutePath))
        val out = runBlocking {
            engine.convert(
                input = input,
                inputRate = srIn,
                cfg = RvcEngine.Config(
                    modelPath = model!!.absolutePath,
                    backend = "cpu",
                    chunkT = 64, // 静态256模型应忽略此值并按256自适应 (静态路径)
                ),
            )
        }

        assertEquals("模型原生采样率", 48000, out.sampleRate)
        val dur = out.audio.size.toDouble() / out.sampleRate
        assertTrue("时长 $dur 应≈2.0s±0.05 (分块切片/去pad)", abs(dur - 2.0) <= 0.05)
        assertTrue("输出含 NaN/Inf", out.audio.all { it.isFinite() })
        val rms = sqrt(out.audio.fold(0.0) { a, v -> a + v * v } / out.audio.size)
        assertTrue("输出几乎静音 rms=$rms", rms > 1e-3)

        // Goertzel 单频检测:220Hz 分量应显著高于150Hz 基线 → 验证 Kotlin 侧 pitch/nsff0 映射
        val seg = out.audio.copyOfRange(out.audio.size / 4, 3 * out.audio.size / 4)
        val g220 = goertzel(seg, out.sampleRate, 220.0)
        val g150 = goertzel(seg, out.sampleRate, 150.0)
        assertTrue("基频映射检查: g220=$g220 应 >3× g150=$g150", g220 > 3 * g150)
    }

    private fun goertzel(x: FloatArray, sr: Int, freq: Double): Double {
        val w = 2 * Math.PI * freq / sr
        val c = 2 * cos(w)
        var s1 = 0.0
        var s2 = 0.0
        for (v in x) {
            val s0 = v + c * s1 - s2
            s2 = s1
            s1 = s0
        }
        return s1 * s1 + s2 * s2 - c * s1 * s2
    }

    /**
     * 动态分块路径 (BYO 主流): 合成5输入动态模型 + 假特征 → 时长必须精确。
     * 假特征: padded48000/320=150帧×2=300=pLen 精确 → (300×480-48000)/48000=2.000s,
     * 任何切片 off-by-one 都会偏 ≥0.01s → 阈值 <0.005 保证整帧偏差即失败。
     */
    @Test
    fun engineE2e_dynamic_path_exact_duration() {
        val dyn = File("D:/DSH_work/synthetic_rvc_dynamic.onnx")
        assumeTrue("synthetic_rvc_dynamic.onnx not found", dyn.exists())

        val engine = RvcEngine(FakeFeatures())
        val srIn = 44100
        val out = runBlocking {
            engine.convert(
                input = sine2s(srIn),
                inputRate = srIn,
                cfg = RvcEngine.Config(modelPath = dyn.absolutePath, backend = "cpu", chunkT = 64),
            )
        }
        assertEquals("合成模型输出采样率", 48000, out.sampleRate)
        val dur = out.audio.size.toDouble() / out.sampleRate
        assertTrue("动态路径时长 $dur 应精确2.0s (<0.005 偏差)", abs(dur - 2.0) < 0.005)
        assertTrue("输出含 NaN/Inf", out.audio.all { it.isFinite() })
    }

    /**
     * round362 分块跳过逐位判据 (确定性模型): keepTail 尾段与全量输出尾段【逐位一致】。
     * 合成模型 Tile(Gather(phone)) 纯确定性 → 精确相等可断言;
     * 真 .pth 模板产物带随机激励 (l_sin_gen RandomNormalLike/RandomUniform),
     * 逐位判据不可能, 由 PthConvertTest.engineKeepTailWithinNoiseFloor 按噪声地板口径验证。
     * 动态路径 chunkT=64 → 1.5s窗(250帧)=3块, keepTail=50 帧只跑尾 1 块 (跳块生效)。
     */
    @Test
    fun engineKeepTailBitExactOnDeterministicModel() {
        val dyn = File("D:/DSH_work/synthetic_rvc_dynamic.onnx")
        assumeTrue("synthetic_rvc_dynamic.onnx not found", dyn.exists())
        val engine = RvcEngine(FakeFeatures())
        // round424: changeRms 仅批量路径 (keepTail=0) → 本测比较 keepTail=0 vs 50,
        // 显式关闭保持"块跳过"语义正交 (changeRms 自身由 changeRmsMatchesInputEnvelope 锁)
        val cfg = RvcEngine.Config(modelPath = dyn.absolutePath, backend = "cpu", chunkT = 64, rmsMixRate = 0f)
        val win = sine2s(16000).copyOfRange(0, 24000) // 1.5s@16k 窗 (与 LiveConverter windowSec 一致)
        runBlocking {
            val live = engine.openLive(cfg)
            try {
                val full = engine.convertWindow(win, cfg, live, keepTailFrames = 0)
                val tail = engine.convertWindow(win, cfg, live, keepTailFrames = 50)
                assertTrue("body 应为 1.5s 窗时长 (72000@48k), 实际 ${full.audio.size}", full.audio.size == 72000)
                assertEquals("keepTail 尾段=body 尾 1/3", full.audio.size / 3, tail.audio.size)
                val expect = full.audio.copyOfRange(full.audio.size - tail.audio.size, full.audio.size)
                org.junit.Assert.assertArrayEquals(
                    "keepTail 尾段应逐位一致 (确定性模型, 跳块不改输出)",
                    expect, tail.audio, 0f,
                )
            } finally {
                engine.closeLive(live)
            }
        }
    }

    /**
     * 真实语音端到端 (11s JFK 样例, D:\DSH_work\jfk.wav): 全链路 + 产出可试听 WAV。
     * 时长应≈输入 (hubert 帧取整差 ≤0.15s), 数值有限, 非静音;
     * 产物 D:\DSH_work\e2e_speech_out.wav 供真机测试前先在 PC 试听效果。
     */
    @Test
    fun engineE2e_real_speech_writes_listenble_wav() {
        val speech = File("D:/DSH_work/jfk.wav")
        assumeTrue("jfk.wav not found", speech.exists())
        val contentvec = File("D:/DSH_work/contentvec_v2.onnx")
        assumeTrue("contentvec_v2.onnx not found", contentvec.exists())
        val model = rvcModel()
        assumeTrue("rvc_whole.onnx not found", model != null)

        val pcm = WavIo.read(speech.absolutePath)
        val engine = RvcEngine(HubertOnnxFeatureExtractor(contentvec.absolutePath))
        val out = runBlocking {
            engine.convert(
                input = pcm.samples,
                inputRate = pcm.sampleRate,
                cfg = RvcEngine.Config(modelPath = model!!.absolutePath, backend = "cpu"),
            )
        }
        assertTrue("输出含 NaN/Inf", out.audio.all { it.isFinite() })
        val inDur = pcm.samples.size.toDouble() / pcm.sampleRate
        val outDur = out.audio.size.toDouble() / out.sampleRate
        assertTrue("时长 out=$outDur 应≈输入 in=$inDur (±0.15s)", abs(outDur - inDur) <= 0.15)
        val rms = sqrt(out.audio.fold(0.0) { a, v -> a + v * v } / out.audio.size)
        assertTrue("输出几乎静音 rms=$rms", rms > 1e-3)

        val outFile = File("D:/DSH_work/e2e_speech_out.wav")
        WavIo.write(outFile.absolutePath, Pcm(out.audio, out.sampleRate))
        assertTrue("试听文件未生成", outFile.exists() && outFile.length() > 100_000)
    }

    /**
     * 输出重采样 (目标五旋钮之一): 模型原生48000 → 设置44100,
     * 断言 sampleRate=44100 且时长保持≈2.0s (重采样按样本数换算, 秒数不变)。
     */
    @Test
    fun engineOutputResampleTo44k1() {
        val model = rvcModel()
        assumeTrue("rvc_whole.onnx not found", model != null)

        val engine = RvcEngine(FakeFeatures())
        val srIn = 44100
        val out = runBlocking {
            engine.convert(
                input = sine2s(srIn),
                inputRate = srIn,
                cfg = RvcEngine.Config(
                    modelPath = model!!.absolutePath,
                    backend = "cpu",
                    outputSampleRate = 44100,
                ),
            )
        }
        assertEquals("输出采样率应为设置值", 44100, out.sampleRate)
        val dur = out.audio.size.toDouble() / out.sampleRate
        assertTrue("时长 $dur 应≈2.0s±0.05 (重采样保秒数)", abs(dur - 2.0) <= 0.05)
        assertTrue("输出含 NaN/Inf", out.audio.all { it.isFinite() })
    }

    /**
     * 协作式取消: cancel 后引擎应在块边界中止 (join<5s), 而不是跑完整个转换
     * (完整转换≈5s; 若引擎不响应取消 → withTimeout 超时 → 测试失败)。
     */
    @Test
    fun engineCancelAbortsPromptly() = runBlocking {
        val model = rvcModel()
        assumeTrue("rvc_whole.onnx not found", model != null)

        val engine = RvcEngine(FakeFeatures())
        val srIn = 44100
        val job = launch {
            engine.convert(
                input = sine2s(srIn),
                inputRate = srIn,
                cfg = RvcEngine.Config(modelPath = model!!.absolutePath, backend = "cpu"),
            )
        }
        delay(200)
        job.cancel()
        withTimeout(5_000) { job.join() }
        assertTrue("job 应为取消态", job.isCancelled)
    }

    /**
     * round419: 实时特征缓存默认关 (质量优先)。round418 A/B 定谳: 缓存的复用/子段提取
     * 特征拼接缝恰落发声边界 → 跳界包络台阶 15.6×背景, 禁用后 3.5× — 默认值不许回翻
     * (性能回归通道 = 显式 liveFeatureCache=true)。
     */
    @Test
    fun liveFeatureCacheDefaultsOff() {
        val cfg = RvcEngine.Config(modelPath = "x.onnx")
        assertTrue("liveFeatureCache 应默认 false", !cfg.liveFeatureCache)
    }

    /**
     * round424: 输出响度包络跟随输入 (参考 change_rms 逐式) —
     * 输出自身包络起伏被压向输入包络 (rate=0.25 → 75% 跟随), rate=0 关闭不变。
     */
    @Test
    fun changeRmsMatchesInputEnvelope() {
        val sr = 16000
        val t = sr * 4
        val input = FloatArray(t) { i -> 0.5f } // 平直输入包络
        // 输出: 0.25Hz 大幅起伏的"波浪" (模型自身动态的极端形态)
        val output = FloatArray(t) { i ->
            (0.2 + 0.5 * (0.5 + 0.5 * kotlin.math.sin(2 * Math.PI * 0.25 * i / sr))).toFloat()
        }
        val fixed = Dsp.changeRms(input, sr, output, sr, 0.25f)
        fun ripple(x: FloatArray): Double {
            val hop = sr / 2
            val env = (0 until x.size / hop).map { k ->
                kotlin.math.sqrt((k * hop until (k + 1) * hop).map { x[it].toDouble() * x[it] }.sum() / hop)
            }
            return (env.max() - env.min()) / env.average()
        }
        val rBefore = ripple(output)
        val rAfter = ripple(fixed)
        assertTrue("包络起伏应显著压低: $rBefore → $rAfter", rAfter < rBefore * 0.6)
        // rate=0 → 不变
        val same = Dsp.changeRms(input, sr, output, sr, 0f)
        for (i in output.indices) assertEquals(output[i], same[i], 0f)
    }

    /** 实验模型位置: 打包源集已迁到 experimentalAssets (发布版剥离), 兼容旧 main/assets */
    private fun rvcModel(): File? = sequenceOf(
        File("src/experimentalAssets/rvc_whole.onnx"),
        File("C:/Users/Administrator/Desktop/Ty_RVC/app/src/experimentalAssets/rvc_whole.onnx"),
        File("src/main/assets/rvc_whole.onnx"),
        File("C:/Users/Administrator/Desktop/Ty_RVC/app/src/main/assets/rvc_whole.onnx"),
    ).firstOrNull { it.exists() }

    /**
     * 真实 contentvec 的长音频分段提取 (round39 的唯一盲区: spy 假特征用的是 len/320 近似公式,
     * 真 hubert 是 (N-400)/320+1): jfk×9 =99s (>81.9s阈值) → 真实分段5次,
     * RVC侧用合成动态模型保持快速; 断言帧数契约对齐后的时长精确 + 有限。
     */
    @Test
    fun realContentvecLongInputChunked() {
        val speech = File("D:/DSH_work/jfk.wav")
        assumeTrue("jfk.wav missing", speech.exists())
        val contentvec = File("D:/DSH_work/contentvec_v2.onnx")
        assumeTrue("contentvec missing", contentvec.exists())
        val dyn = File("D:/DSH_work/synthetic_rvc_dynamic.onnx")
        assumeTrue("synthetic dynamic missing", dyn.exists())

        val one = WavIo.read(speech.absolutePath)
        val reps =9 //11s×9 =99s > 阈值
        val input = FloatArray(one.samples.size * reps)
        for (r in 0 until reps) one.samples.copyInto(input, r * one.samples.size)

        val engine = RvcEngine(HubertOnnxFeatureExtractor(contentvec.absolutePath))
        val t0 = System.currentTimeMillis()
        val out = runBlocking {
            engine.convert(
                input = input,
                inputRate = one.sampleRate,
                cfg = RvcEngine.Config(modelPath = dyn.absolutePath, backend = "cpu", chunkT = 64),
            )
        }
        val elapsed = (System.currentTimeMillis() - t0) / 1000.0
        assertTrue("输出含 NaN/Inf", out.audio.all { it.isFinite() })
        val dur = out.audio.size.toDouble() / out.sampleRate
        //99s输入 → padded1,600,000 → hubert帧5000 →×2=10000=pLenAll → 时长精确99.0s
        assertTrue("时长 $dur 应≈99s±0.3 (真hubert帧契约, elapsed=${elapsed}s)", abs(dur - 99.0) <= 0.3)
    }

    /**
     * 取消必须在分段特征提取的段边界生效 — 否则长音频(10min≈30段)点取消要等全部段
     * 跑完才响应。SlowSpy 每段200ms →120ms 时取消 → 段1结束后的下一边界即抛出。
     */
    @Test
    fun cancelDuringFeatureExtractionStopsEarly() {
        val dyn = File("D:/DSH_work/synthetic_rvc_dynamic.onnx")
        assumeTrue("synthetic dynamic model missing", dyn.exists())

        val spy = SlowSpyFeatures(delayMs = 200)
        val engine = RvcEngine(spy)
        val srIn = 16000
        val input = FloatArray(srIn * 100) { i -> //100s →5段
            val env = (0.3 + 0.7 * kotlin.math.sin(2 * Math.PI * 0.5 * i / srIn)).toFloat()
            (env * (0.4 * kotlin.math.sin(2 * Math.PI * 220.0 * i / srIn))).toFloat()
        }
        val callsAfterCancel = runBlocking {
            val job = launch { // runBlocking 作用域内 → CoroutineScope.launch
                engine.convert(
                    input = input,
                    inputRate = srIn,
                    cfg = RvcEngine.Config(modelPath = dyn.absolutePath, backend = "cpu", chunkT = 64),
                )
            }
            delay(120) // ≈第1段 (200ms) 中途
            job.cancelAndJoin()
            spy.calls
        }
        assertTrue("取消后不应跑完全部5段 (calls=$callsAfterCancel)", callsAfterCancel < 5)
    }

    /** 每段耗时的假特征: 给取消留出观察窗口 */
    private class SlowSpyFeatures(private val delayMs: Long) : FeatureExtractor {
        var calls = 0
        override fun extract(pcm16k: FloatArray): Array<FloatArray> {
            calls++
            Thread.sleep(delayMs)
            val frames = pcm16k.size / 320
            return Array(frames) { i -> FloatArray(768) { d -> (((i * 31 + d * 17) % 100) - 50) / 250f } }
        }
    }

    /**
     * 长音频分段特征提取: 超阈值(≈82s)必须分段 — 否则整段自注意力 T² 在手机上必 OOM
     * (5min音频 T=15000 → 注意力临时≈14GB)。断言: 分段调用≥2 + 时长仍精确 + 有限。
     */
    @Test
    fun longInputUsesChunkedFeatureExtraction() {
        val dyn = File("D:/DSH_work/synthetic_rvc_dynamic.onnx")
        assumeTrue("synthetic dynamic model missing", dyn.exists())

        val spy = SpyFeatures()
        val engine = RvcEngine(spy)
        val srIn = 16000
        val input = FloatArray(srIn * 100) { i -> //100s > 阈值≈81.9s
            val env = (0.3 + 0.7 * kotlin.math.sin(2 * Math.PI * 0.5 * i / srIn)).toFloat()
            (env * (0.4 * kotlin.math.sin(2 * Math.PI * 220.0 * i / srIn))).toFloat()
        }
        val out = runBlocking {
            engine.convert(
                input = input,
                inputRate = srIn,
                cfg = RvcEngine.Config(modelPath = dyn.absolutePath, backend = "cpu", chunkT = 64),
            )
        }
        assertTrue("应分段调用特征提取 (calls=${spy.calls})", spy.calls >= 2)
        assertTrue("输出含 NaN/Inf", out.audio.all { it.isFinite() })
        val dur = out.audio.size.toDouble() / out.sampleRate
        assertTrue("时长 $dur 应≈100s±0.15 (帧数契约对齐)", abs(dur - 100.0) <= 0.15)
    }

    /** 计数型假特征: 每段返回 len/320 帧 (验证引擎的分段调度与拼接) */
    private class SpyFeatures : FeatureExtractor {
        var calls = 0
        override fun extract(pcm16k: FloatArray): Array<FloatArray> {
            calls++
            val frames = pcm16k.size / 320
            return Array(frames) { i -> FloatArray(768) { d -> (((i * 31 + d * 17) % 100) - 50) / 250f } }
        }
    }

    /** 2.0s: 220Hz基频+谐波+0.5Hz包络 (与 PC E2E/探针同款输入) */
    private fun sine2s(srIn: Int): FloatArray = FloatArray(srIn * 2) { i ->
        val tt = i.toDouble() / srIn
        val env = (0.3 + 0.7 * kotlin.math.sin(2 * Math.PI * 0.5 * tt)).toFloat()
        (env * (0.4 * kotlin.math.sin(2 * Math.PI * 220.0 * tt) +
            0.2 * kotlin.math.sin(2 * Math.PI * 440.0 * tt) +
            0.1 * kotlin.math.sin(2 * Math.PI * 880.0 * tt))).toFloat()
    }

    /** 假特征提取器 (与探针 FakeFeatureExtractor 同款): 50Hz×768 确定性伪随机 */
    private class FakeFeatures : FeatureExtractor {
        override fun extract(pcm16k: FloatArray): Array<FloatArray> {
            val frames = pcm16k.size / 320
            return Array(frames) { i ->
                FloatArray(768) { d -> (((i * 31 + d * 17) % 100) - 50) / 250f }
            }
        }
    }
}
