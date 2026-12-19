package com.example.kernelsustyleuikit.engine.pthkit

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import com.example.kernelsustyleuikit.engine.ModelValidator
import com.example.kernelsustyleuikit.engine.HubertOnnxFeatureExtractor
import com.example.kernelsustyleuikit.engine.RvcEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * .pth→ONNX 应用内转换端到端 (MicMask移植, round326): 真实 .pth + 真实 pthkit.zip 全链。
 * 机制覆盖: MiniZip(PyTorch zip/ZIP64) + pickle解释器 + plan权重配方(wn折叠/T/row0) +
 *   protobuf追加拼模型 + 8段校准 + int8 QDQ量化 + ORT加载试运行 +
 *   ModelValidator 流式契约校验 + 引擎 L35 铺窗 (65帧上下文/35帧输出, 输出对齐窗口末)。
 * 夹具缺失时按 JUnit Assume 跳过 (与 RvcEngineE2eTest 同法)。
 */
class PthConvertTest {

    companion object {
        private var cached: PthConverter.Result? = null

        /** 整个测试 JVM 内只转换一次 (三处测试共用) */
        @Synchronized
        fun converted(): PthConverter.Result? {
            cached?.let { return it }
            val pth = listOf("D:/DSH/works/Axiaoqiu/shaoyu-xiaoqiu.pth")
                .map { File(it) }.firstOrNull { it.isFile } ?: return null
            val kit = listOf("src/main/assets/pthkit.zip", "C:/Users/Administrator/Desktop/Ty_RVC/app/src/main/assets/pthkit.zip")
                .map { File(it) }.firstOrNull { it.isFile } ?: return null
            val outDir = File(System.getProperty("java.io.tmpdir"), "tyrvc_pthtest").also { it.mkdirs() }
            val out = File(outDir, "xiaoqiu_converted.onnx")
            if (out.exists()) out.delete()
            val t0 = System.currentTimeMillis()
            val r = PthConverter.convert(pth, kit, out, threads = 4) {}
            println("convert done in ${System.currentTimeMillis() - t0}ms size=${out.length() shr 20}MB sr=${r.sampleRate}")
            cached = r
            return r
        }
    }

    @Test
    fun convertRealPthProducesRunnableQdqModel() {
        val r = converted()
        assumeTrue("转换夹具缺失 (.pth/pthkit.zip)", r != null)
        val out = r!!.file
        assertTrue("输出不存在", out.isFile)
        assertEquals("采样率来自 .pth config", 48000, r.sampleRate)
        assertEquals("版本", "v2", r.version)

        // cal.bin 真实人声特征作试运行输入 (从工具包现解)
        val kit = listOf("src/main/assets/pthkit.zip", "C:/Users/Administrator/Desktop/Ty_RVC/app/src/main/assets/pthkit.zip")
            .map { File(it) }.first { it.isFile }
        val work = File(out.parentFile, "kitcal").also { it.mkdirs() }
        ZipInputStream(kit.inputStream().buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.name == "cal.bin") File(work, "cal.bin").outputStream().use { z.copyTo(it) }
            }
        }
        val cal = PthImport.readCal(File(work, "cal.bin"), emb = 768)
        assertTrue("cal 段数不足", cal.phone.isNotEmpty())

        val env = OrtEnvironment.getEnvironment()
        // round354 双模块产物: 主模型=core({phone,pitch,切割集}, L35契约) + 配对 <stem>.sin.onnx
        val sinFile = File(out.parentFile, out.name.removeSuffix(".onnx") + ".sin.onnx")
        assertTrue("配对正弦模块缺失", sinFile.isFile)
        env.createSession(sinFile.absolutePath).use { sinS ->
            env.createSession(out.absolutePath).use { s ->
                assertTrue("core 应含 phone/pitch", s.inputNames.toSet().containsAll(setOf("phone", "pitch")))
                assertTrue("输出应含 audio", "audio" in s.outputNames.toSet())

                val t = 100L
                val feeds = LinkedHashMap<String, OnnxTensor>()
                var sinRes: OrtSession.Result? = null
                try {
                    feeds["phone"] = OnnxTensor.createTensor(
                        env, java.nio.FloatBuffer.wrap(cal.phone[0]), longArrayOf(1, t, 768)
                    )
                    feeds["pitch"] = OnnxTensor.createTensor(
                        // round403: 模板全图 INT64→INT32 (QNN 不收 INT64) — pitch 声明 INT32
                        env, java.nio.IntBuffer.wrap(cal.pitch[0].map { it.toInt() }.toIntArray()), longArrayOf(1, t)
                    )
                    val f = OnnxTensor.createTensor(
                        env, java.nio.FloatBuffer.wrap(cal.pitchf[0]), longArrayOf(1, t)
                    )
                    // round401 相位穿线: 新 sin 模板带 phase0 输入 — 试跑喂 0 (缺喂报 Missing Input)
                    val p0 = if ("phase0" in sinS.inputNames) {
                        OnnxTensor.createTensor(env, java.nio.FloatBuffer.wrap(floatArrayOf(0f)), longArrayOf(1))
                    } else {
                        null
                    }
                    try {
                        val sfeeds = LinkedHashMap<String, OnnxTensor>()
                        sfeeds[sinS.inputNames.first { it != "phase0" }] = f
                        if (p0 != null) sfeeds["phase0"] = p0
                        sinRes = sinS.run(sfeeds)
                    } finally {
                        f.close()
                        p0?.close()
                    }
                    for ((oi, nm) in sinS.outputNames.withIndex()) {
                        // round390: 常量边界已折叠进模板图 — 只喂 core 声明的输入
                        if (nm in s.inputNames) feeds[nm] = sinRes[oi] as OnnxTensor
                    }
                    s.run(feeds).use { res ->
                        assertTrue("无输出", res.size() > 0)
                        val flat = flatten(res[0].value)
                        assertTrue("音频含非有限值", flat.all { kotlin.math.abs(it) < 1e6f })
                        val peak = flat.maxOf { kotlin.math.abs(it) }
                        println("audio samples=${flat.size} peak=$peak")
                        // L35 模板: 100帧窗口 → 输出=末端35帧; fixture=v2/48k → 35×480=16800
                        assertEquals("L35@48k 输出应=16800 samples (35帧×480)", 16800, flat.size)
                        assertTrue("输出峰值过小(疑似静音): peak=$peak", peak > 1e-3f)
                    }
                } finally {
                    sinS.outputNames.forEach { feeds.remove(it) }
                    feeds.values.forEach { it.close() }
                    try { sinRes?.close() } catch (_: Throwable) {}
                }
            }
        }
        work.deleteRecursively()
    }

    /** ModelValidator 拆分契约 (round354): 配对 <stem>.sin.onnx 自动查找; 缺配对拒绝 */
    @Test
    fun validatorAcceptsSplitContractWithPairedSin() {
        val r = converted()
        assumeTrue("转换夹具缺失", r != null)

        // 同目录配对 → 自动拆分校验通过 (模板派生=L35 契约, 采样率与流式模板同规则需已知值)
        val v = ModelValidator.validate(r!!.file.absolutePath, {}, knownSampleRate = 48000)
        assertEquals("拆分模型采样率=已知值", 48000, v.sampleRate)
        assertEquals("输入=phone,pitch+激励 (round390 常量边界折叠后)", 3, v.inputNames.size)
        assertTrue("输出名含 audio", "audio" in v.outputNames.toSet())

        // 缺已知采样率 (L35 反推歧义) → 拒绝, 与流式模板同规则
        val ex0 = runCatching { ModelValidator.validate(r.file.absolutePath, {}) }.exceptionOrNull()
        assertTrue("缺采样率应拒绝, 实际=${ex0?.message}", ex0 is ModelValidator.ValidationException)

        // 孤立拷贝 (无配对件) → 应报缺正弦模块
        val iso = File(r.file.parentFile, "iso_no_sin").also { it.mkdirs() }
        val isoFile = File(iso, r.file.name)
        r.file.copyTo(isoFile, overwrite = true)
        try {
            val ex = runCatching { ModelValidator.validate(isoFile.absolutePath, {}) }
                .exceptionOrNull()
            assertTrue("缺配对应拒绝, 实际=${ex?.message}", ex is ModelValidator.ValidationException)
            assertTrue("应提示正弦模块: ${ex!!.message}", ex.message!!.contains("正弦"))
        } finally {
            iso.deleteRecursively()
        }
    }

    /**
     * round404 NPU 形态契约 (目标③): 产品对必须与【两机 HTP 实证可跑的探针形态】结构对齐 —
     *  ① 模型输入不得 INT64 (QNN 不收 INT64 输入: round390 rank-0 常量实锤 + round403
     *     pitch 输入实锤; 探针 core=全 INT32/FLOAT 输入 + 内部 INT64 健在 → 只看输入)
     *  ② 输入全静态 (0.0.162 动态形状定凶: 探针对全静态编译过, 产品对 'unk' 必败)
     *  ③ f32 形态, 零 Q/DQ 节点 (0.0.166; QDQ 857 节点为编译失败最大疑嫌, 探针 f32 实证可跑)
     *  ④ 配对 sin 声明 phase0 (round401 相位穿线边界, 缺则块间相位链断=割裂)
     * 本契约锁死三箭修复, 任一被破坏 → NPU 回归。
     */
    @Test
    fun productPairMatchesNpuProvenForm() {
        val r = converted()
        assumeTrue("转换夹具缺失", r != null)
        val env = OrtEnvironment.getEnvironment()
        env.createSession(r!!.file.absolutePath).use { s ->
            for ((name, info) in s.inputInfo) {
                val ti = info.info as TensorInfo
                assertTrue("输入 $name 不应为 INT64 (QNN 不收 INT64 输入): ${ti.type}", ti.type != OnnxJavaType.INT64)
                for (d in ti.shape) {
                    assertTrue(
                        "输入 $name 必须全静态 (QNN 不收动态形状): ${ti.shape.contentToString()}",
                        d > 0,
                    )
                }
            }
        }
        // f32 形态: 图内不得有 Q/DQ 节点 (op_type 以字符串存于 protobuf)
        val txt = String(r.file.readBytes(), Charsets.ISO_8859_1)
        assertTrue("产品对应为 f32 形态 (图内发现 QuantizeLinear)", !txt.contains("QuantizeLinear"))
        assertTrue("产品对应为 f32 形态 (图内发现 DequantizeLinear)", !txt.contains("DequantizeLinear"))
        // 配对 sin: phase0 (相位穿线) + f0 输入
        val sinFile = File(r.file.parentFile, r.file.name.removeSuffix(".onnx") + ".sin.onnx")
        assertTrue("缺配对 sin 模块", sinFile.isFile)
        env.createSession(sinFile.absolutePath).use { s2 ->
            assertTrue("sin 应声明 phase0 (相位穿线): ${s2.inputNames}", "phase0" in s2.inputNames)
            assertTrue("sin 应有 f0 输入 (nsff0/pitchf)", s2.inputNames.any { it == "nsff0" || it == "pitchf" })
        }
    }

    /**
     * round408 QDQ 对照路径回归 (目标③ 的 A/B 开关不许带病): emitF32=false 走 int8
     * 校准+量化全链 — 产物应含 Q/DQ 节点、ModelValidator 接受、引擎可跑。真机 HTP 判决
     * 若需 QDQ 对照, 一行切换即用 (生产默认 f32 由 productPairMatchesNpuProvenForm 锁)。
     */
    @Test
    fun qdqEmitPathStillRunnable() {
        val pth = File("D:/DSH/works/Axiaoqiu/shaoyu-xiaoqiu.pth")
        assumeTrue("夹具 .pth 缺失", pth.isFile)
        val kit = listOf("src/main/assets/pthkit.zip", "C:/Users/Administrator/Desktop/Ty_RVC/app/src/main/assets/pthkit.zip")
            .map { File(it) }.firstOrNull { it.isFile }
        assumeTrue("pthkit.zip 缺失", kit != null)
        val outDir = File(System.getProperty("java.io.tmpdir"), "tyrvc_pthtest_qdq").also { it.mkdirs() }
        val out = File(outDir, "xiaoqiu_qdq.onnx")
        if (out.exists()) out.delete()
        val r = PthConverter.convert(pth, kit!!, out, threads = 4, emitF32 = false) {}
        assertTrue("QDQ 产物为空", r.file.isFile && r.file.length() > 0)
        val txt = String(r.file.readBytes(), Charsets.ISO_8859_1)
        assertTrue("QDQ 路径产物应含 QuantizeLinear (量化未生效?)", txt.contains("QuantizeLinear"))
        val v = ModelValidator.validate(r.file.absolutePath, {}, knownSampleRate = 48000)
        assertEquals("QDQ 对采样率", 48000, v.sampleRate)
        val engine = RvcEngine(FakeFeatures())
        val cfg = RvcEngine.Config(
            modelPath = r.file.absolutePath,
            sinModelPath = ModelValidator.pairedSinIfExists(r.file.absolutePath),
            backend = "cpu",
        )
        val res = runBlocking { engine.convert(FloatArray(16000) { 0.01f }, 16000, cfg) }
        assertTrue("QDQ 路径引擎输出非有限", res.audio.all { it.isFinite() })
    }

    /**
     * round409 phaseEnd 跨跳接力契约 (目标② 尾块): 实时链 LiveConverter 的
     * phaseCarry=out.phaseEnd 接力依赖两个引擎语义 — ①phaseEnd 对 phaseStart 线性
     * (差恰=注入值 mod 1) ②phaseEnd 由 f0 前缀确定 (与随机激励噪声无关, 同参可复现)。
     * 二者任一破坏 → 跨跳相位链断 → 实时"糊断"回归。round417 起窗移与保留帧解耦
     * (phaseShiftFrames 显式传前移帧数), 见 phaseEndAdvancesByShiftNotKeepTail。
     */
    @Test
    fun phaseEndRelayContract() {
        val r = converted()
        assumeTrue("转换夹具缺失", r != null)
        val engine = RvcEngine(FakeFeatures())
        val cfg = RvcEngine.Config(
            modelPath = r!!.file.absolutePath,
            sinModelPath = ModelValidator.pairedSinIfExists(r.file.absolutePath),
            backend = "cpu",
        )
        // 220Hz 窗 (与相位测试同款), 两跳同窗只变 phaseStart
        val w = FloatArray(16000) { i ->
            (0.3 * sin(2 * Math.PI * 220 * i / 16000.0)).toFloat()
        }
        val live = engine.openLive(cfg)
        val h1 = runBlocking { engine.convertWindow(w, cfg, live, keepTailFrames = 32, phaseStart = 0.0) }
        val h2 = runBlocking { engine.convertWindow(w, cfg, live, keepTailFrames = 32, phaseStart = 0.314) }
        val h1b = runBlocking { engine.convertWindow(w, cfg, live, keepTailFrames = 32, phaseStart = 0.0) }
        engine.closeLive(live)

        // ② 确定性: 同参两跑 phaseEnd 必须一致 (与随机噪声无关)
        assertEquals("phaseEnd 应由 f0 前缀确定 (噪声无关)", h1.phaseEnd, h1b.phaseEnd, 0.0)
        // ① 线性性: phaseStart+0.314 → phaseEnd 恰 +0.314 (mod 1)
        var d = (h2.phaseEnd - h1.phaseEnd) % 1.0
        if (d < 0) d += 1.0
        val err = minOf(abs(d - 0.314), abs(1.0 - d - 0.314))
        assertTrue("phaseEnd 对 phaseStart 应线性 (δ=0.314): 实测 d=$d err=$err", err < 1e-9)
    }

    /**
     * round417 相位接力解耦: phaseEnd 必须按【窗口内容前移帧数】(shift) 推进, 与保留帧数
     * (keepTail) 无关。重叠请求拼接使 keepTail=33 > shift=32 — 回归: 沿用 keepTail 推进 =
     * 每跳相位误差 1 帧 (frac(f0·10ms)≈0.2) → 跳界相位跳变 (PC 实时模拟响度台阶 18× 实证)。
     */
    @Test
    fun phaseEndAdvancesByShiftNotKeepTail() {
        val r = converted()
        assumeTrue("转换夹具缺失", r != null)
        val engine = RvcEngine(FakeFeatures())
        val cfg = RvcEngine.Config(
            modelPath = r!!.file.absolutePath,
            sinModelPath = ModelValidator.pairedSinIfExists(r.file.absolutePath),
            backend = "cpu",
        )
        val w = FloatArray(16000) { i ->
            (0.3 * sin(2 * Math.PI * 220 * i / 16000.0)).toFloat()
        }
        val live = engine.openLive(cfg)
        val base = runBlocking { engine.convertWindow(w, cfg, live, keepTailFrames = 32, phaseStart = 0.0) }
        val decoupled = runBlocking {
            engine.convertWindow(w, cfg, live, keepTailFrames = 33, phaseStart = 0.0, phaseShiftFrames = 32)
        }
        val legacy = runBlocking { engine.convertWindow(w, cfg, live, keepTailFrames = 33, phaseStart = 0.0) }
        engine.closeLive(live)

        assertEquals(
            "keepTail=33+shift=32 应与 keepTail=32 同相位端点 (都推进 Φ[32])",
            base.phaseEnd, decoupled.phaseEnd, 0.0,
        )
        var d = (legacy.phaseEnd - base.phaseEnd) % 1.0
        if (d < 0) d += 1.0
        val dist = minOf(d, 1.0 - d)
        assertTrue("keepTail=33 默认推进应≠Φ[32] (1帧差=frac(220·10ms)=0.2), 实测 dist=$dist", dist > 0.05)
    }

    /**
     * round412 音调轮廓保真 (用户实测: "六(第四声)→留(第二声)" = 轮廓被扭 + 颤音):
     * 平包络合成第四声 (220→140Hz 下滑) + 第二声 (140→220Hz 上滑) → 真 contentvec +
     * 真对转换 → 输出降采样自相关逐 25ms 测 f0。判据:
     *  ① 下滑段斜率<0 且 上滑段>0 (方向不许翻 — "六变留"直接判据)
     *  ② 去趋势后帧间 f0 抖动 < 8% (颤音量化, 平包络下无内容包络污染)
     *  ③ 块间 RMS 阶跃 (平包络) — 块实现差的干净读数 (round411b 被 AM 污染的那项)
     * 轮廓全打印 → 轮廓形状可直接人读。
     */
    @Test
    fun toneContourFidelity() {
        val r = converted()
        assumeTrue("转换夹具缺失", r != null)
        val srIn = 44100
        // 平包络长扫频 (4s, round413 拉长): [0,1.5)=220→140 下滑, [1.5,2.0)=静音,
        // [2.0,3.5)=140→220 上滑 — 段长 1.5s 让块间 RMS 阶跃有 ≥3 块/段可采
        val input = FloatArray(srIn * 4)
        var phase = 0.0
        for (i in 0 until (srIn * 3.5).toInt()) {
            val t = i.toDouble() / srIn
            val f = when {
                t < 1.5 -> 220.0 + (140.0 - 220.0) * (t / 1.5)
                t < 2.0 -> -1.0
                else -> 140.0 + (220.0 - 140.0) * ((t - 2.0) / 1.5)
            }
            if (f > 0) {
                phase += 2 * Math.PI * f / srIn
                input[i] = (0.4 * sin(phase)).toFloat()
            }
        }
        // round413 双提取器 A/B: 用户导入线 = q8 contentvec (带 attention_mask),
        // 合成基线 = 全精度 — "合成干净/真实语音颤" 的第一嫌疑即特征模型差异
        for ((vecPath, label) in listOf(
            "D:/DSH_work/contentvec_v2.onnx" to "full",
            "C:/Users/Administrator/Desktop/Ty_RVC/tools/Models/contentvec_768l12_q8.onnx" to "q8",
        )) {
            val contentvec = File(vecPath)
            if (!contentvec.exists()) {
                println("[tone][$label] SKIP: $vecPath 未就位")
                continue
            }
        val engine = RvcEngine(HubertOnnxFeatureExtractor(contentvec.absolutePath))
        val out = runBlocking {
            engine.convert(
                input = input, inputRate = srIn,
                cfg = RvcEngine.Config(
                    modelPath = r!!.file.absolutePath,
                    sinModelPath = com.example.kernelsustyleuikit.engine.ModelValidator
                        .pairedSinIfExists(r.file.absolutePath),
                    backend = "cpu",
                ),
            )
        }
        val a = out.audio
        val sr = out.sampleRate
        // 降采样到 12k (均值池化×4) — 自相关测 f0 的算量减 16 倍
        val dsf = FloatArray(a.size / 4)
        for (i in dsf.indices) {
            dsf[i] = (a[i * 4] + a[i * 4 + 1] + a[i * 4 + 2] + a[i * 4 + 3]) / 4f
        }
        val srD = sr / 4

        // 自相关 f0 逐 25ms 帧 (lag 对应 80-400Hz); 首峰优先 (≥0.85×max) 防八度误判
        // (全局峰会选到 2×周期 → 上滑段 140-220Hz 读成 70-110 的假象, round412 实测)
        fun f0At(tSec: Double): Double {
            val c = (tSec * srD).toInt()
            val w = srD / 40 // 25ms
            val lo = srD / 400
            val hi = srD / 80
            var best = -1.0
            for (lag in lo until hi) {
                var acc = 0.0
                for (n in 0 until w) {
                    if (c + n + lag >= dsf.size) break
                    acc += dsf[c + n] * dsf[c + n + lag]
                }
                if (acc > best) best = acc
            }
            if (best <= 0) return 0.0
            for (lag in lo until hi) {
                var acc = 0.0
                for (n in 0 until w) {
                    if (c + n + lag >= dsf.size) break
                    acc += dsf[c + n] * dsf[c + n + lag]
                }
                if (acc >= 0.85 * best) return srD.toDouble() / lag
            }
            return srD.toDouble() / hi
        }
        // 轮廓打印 (100ms 栅格)
        val grid = ArrayList<Pair<Double, Double>>()
        var tt = 0.1
        while (tt < 3.5) {
            grid.add(tt to f0At(tt))
            tt += 0.1
        }
        println("[tone][$label] f0轮廓: " + grid.joinToString { "%.1fs=%.0f".format(Locale.US, it.first, it.second) })
        // ① 斜率方向 (段首/段末两点差分, 避开端点模糊)
        val fall = f0At(0.20) - f0At(1.30) // 下滑段首−末: 正=下降保持
        val rise = f0At(3.30) - f0At(2.20) // 上滑段末−首: 正=上升保持
        println("[tone][$label] 下滑差(0.20→1.30)=$fall 上滑差(2.20→3.30)=$rise")
        // ② 帧间 f0 抖动 (去趋势): 只取有声段 [0.08,0.32] 与 [0.73,1.02] (静音段垃圾帧
        // 与扫频自身斜率会污染), 相邻差减中位差 = 抖动; 输入侧同法参照 → 跟踪器噪声
        // vs 真实管线抖动分离 (round412b: 首版 11% 含斜率 3.3% + 静音垃圾, 不可解读)
        fun jitterOf(seg: (Double) -> Double, t0: Double, t1: Double): Double {
            val diffs = ArrayList<Double>()
            var prev = -1.0
            var t = t0
            while (t <= t1) {
                val f = seg(t)
                if (f in 100.0..280.0) {
                    if (prev > 0) diffs.add(f - prev)
                    prev = f
                } else {
                    prev = -1.0
                }
                t += 0.025
            }
            if (diffs.size < 4) return 0.0
            val med = diffs.sorted()[diffs.size / 2]
            var acc = 0.0
            for (d in diffs) acc += (d - med) * (d - med)
            var meanF = 0.0
            var tn = 0
            var tt2 = t0
            while (tt2 <= t1) {
                val f = seg(tt2)
                if (f in 100.0..280.0) { meanF += f; tn++ }
                tt2 += 0.025
            }
            meanF /= maxOf(tn, 1)
            return kotlin.math.sqrt(acc / diffs.size) / meanF
        }
        val wobOut = (jitterOf({ t -> f0At(t) }, 0.08, 0.32) + jitterOf({ t -> f0At(t) }, 0.73, 1.02)) / 2
        // 输入参照: 合成扫频经同一跟踪器 (已知平滑 → 读数=跟踪器噪声底)
        val dsIn = FloatArray(input.size / 4)
        for (i in dsIn.indices) {
            dsIn[i] = (input[i * 4] + input[i * 4 + 1] + input[i * 4 + 2] + input[i * 4 + 3]) / 4f
        }
        fun f0In(tSec: Double): Double {
            val c = (tSec * srD).toInt()
            val w = srD / 40
            val lo = srD / 400
            val hi = srD / 80
            var best = -1.0
            for (lag in lo until hi) {
                var acc2 = 0.0
                for (n in 0 until w) {
                    if (c + n + lag >= dsIn.size) break
                    acc2 += dsIn[c + n] * dsIn[c + n + lag]
                }
                if (acc2 > best) best = acc2
            }
            if (best <= 0) return 0.0
            for (lag in lo until hi) {
                var acc2 = 0.0
                for (n in 0 until w) {
                    if (c + n + lag >= dsIn.size) break
                    acc2 += dsIn[c + n] * dsIn[c + n + lag]
                }
                if (acc2 >= 0.85 * best) return srD.toDouble() / lag
            }
            return srD.toDouble() / hi
        }
        val wobIn = (jitterOf({ t -> f0In(t) }, 0.08, 0.32) + jitterOf({ t -> f0In(t) }, 0.73, 1.02)) / 2
        println("[tone] f0抖动(去趋势,相对): 输出=$wobOut 输入参照=$wobIn (输出≫参照=管线真抖动; 门槛0.08)")
        // ③ 块间 RMS 阶跃 — 只取有声段 (1.5s 段 ≥3 块/段; round413 拉长信号后不再饥饿)
        val blockN = 32 * (sr / 100)
        var stepSum = 0.0
        var stepCnt = 0
        var prevRms = -1.0
        for (span in listOf(0.20..1.40, 2.20..3.40)) {
            var bb = (span.start * sr).toInt()
            val end = (span.endInclusive * sr).toInt()
            while (bb + blockN <= end) {
                var acc3 = 0.0
                for (n in bb until bb + blockN) {
                    val v = a[n].toDouble()
                    acc3 += v * v
                }
                val rms = kotlin.math.sqrt(acc3 / blockN)
                if (prevRms > 1e-6 && rms > 1e-6) {
                    stepSum += kotlin.math.abs(rms - prevRms) / ((rms + prevRms) / 2)
                    stepCnt++
                }
                prevRms = rms
                bb += blockN
            }
            prevRms = -1.0
        }
        val stepRel = if (stepCnt > 0) stepSum / stepCnt else 0.0
        println("[tone][$label] 块间RMS阶跃(有声段,相对)=${"%.4f".format(Locale.US, stepRel)} (n=$stepCnt)")
        println("[tone][$label] f0抖动(去趋势)=${"%.4f".format(Locale.US, wobOut)} (输入参照=$wobIn)")
        if (label == "full") {
            // 断言只锁全精度基线 (q8 仅对照观测 — 若 q8 明显更差即用户"颤"的嫌疑源)
            assertTrue("第四声方向应保持下降 (六→留=翻转): $fall", fall > 8)
            assertTrue("第二声方向应保持上升 (六→留=翻转): $rise", rise > 8)
            assertTrue("颤音过大: 输出抖动=$wobOut > 0.08 (参照=$wobIn)", wobOut < 0.08)
        }
        } // round413 双提取器循环
    }

    /**
     * round405 激励相位穿线·JVM 确定性回归 (此前仅 python 侧验证):
     * 用真实转换的 sin 模板 + 引擎 φ0 公式 (φ0=frac(Σ_{i<s} f0/100)) 跑两块相邻窗
     * (输出区=窗尾 35 帧, 步距 32 → 重叠区=全局帧 [32,35)), 重叠区正弦相位应逐块一致;
     * 未穿线时相位跳 = frac(220×0.32)圈 = 0.4圈 ≈ 2.51rad。判据: 重叠区投影法估相位
     * (随机噪声不相关, N=1440 平均后相位误差 ≪), 门槛 0.2rad。
     */
    @Test
    fun sinPhaseThreadsContinuityAcrossBlocks() {
        val r = converted()
        assumeTrue("转换夹具缺失", r != null)
        val sinFile = File(r!!.file.parentFile, r.file.name.removeSuffix(".onnx") + ".sin.onnx")
        assumeTrue("缺配对 sin", sinFile.isFile)
        val env = OrtEnvironment.getEnvironment()
        val f0 = 220.0
        val win = FloatArray(100) { f0.toFloat() }
        env.createSession(sinFile.absolutePath).use { s ->
            val f0Name = s.inputNames.first { it != "phase0" }
            val excIdx = s.outputNames.toList().indexOfFirst { it.contains("l_sin_gen") }
            assertTrue("sin 输出缺激励张量", excIdx >= 0)

            fun runBlock(phase0: Double): FloatArray {
                val feeds = LinkedHashMap<String, OnnxTensor>()
                try {
                    feeds[f0Name] = OnnxTensor.createTensor(
                        env, java.nio.FloatBuffer.wrap(win), longArrayOf(1, 100),
                    )
                    if ("phase0" in s.inputNames) {
                        feeds["phase0"] = OnnxTensor.createTensor(
                            env, java.nio.FloatBuffer.wrap(floatArrayOf(phase0.toFloat())), longArrayOf(1),
                        )
                    }
                    s.run(feeds).use { res -> return flatten(res[excIdx].value) }
                } finally {
                    feeds.values.forEach { it.close() }
                }
            }

            fun phaseAt(x: FloatArray, off: Int, n: Int, globalOff: Int): Double {
                var re = 0.0
                var im = 0.0
                for (j in 0 until n) {
                    val t = 2 * Math.PI * f0 * (globalOff + j) / 48000.0
                    re += x[off + j] * cos(t)
                    im -= x[off + j] * sin(t)
                }
                return kotlin.math.atan2(im, re)
            }

            val a = runBlock(0.0) // 块A 输出区 = 全局帧 [0,35)
            val phi0 = (32 * f0 / 100.0) % 1.0 // 引擎公式: frac(Σ_{i<32} 220/100)=frac(70.4)
            val b = runBlock(phi0) // 块B 输出区 = 全局帧 [32,67)
            val sr = 32 * 480 // 重叠区全局起点 (样本)
            val pa = phaseAt(a, sr, 3 * 480, sr)
            val pb = phaseAt(b, 0, 3 * 480, sr)
            var d = Math.abs(pa - pb) % (2 * Math.PI)
            if (d > Math.PI) d = 2 * Math.PI - d
            println("[phase0] overlap dphi=${"%.4f".format(Locale.US, d)}rad (未穿线≈2.51)")
            assertTrue("激励相位应连续 (穿线): Δφ=$d rad (未穿线≈2.51)", d < 0.2)
        }
    }

    /**
     * 引擎 L35 铺窗 E2E: 4s 输入 (前2s=220Hz, 后2s=440Hz 阶跃) → 输出时长≈4s +
     * 前段220主导 / 后段440主导 → 验证 65帧上下文窗口 + 35帧输出拼接的【帧对齐】
     * (时长由构造保证, 阶跃位置才是对齐的判据; 窗口错位会把阶跃挪位或糊掉)。
     */
    @Test
    fun engineL35WindowedConversionTracksPitchStep() {
        val r = converted()
        assumeTrue("转换夹具缺失", r != null)
        val contentvec = File("D:/DSH_work/contentvec_v2.onnx")
        assumeTrue("contentvec_v2.onnx not found", contentvec.exists())

        val srIn = 44100
        val durIn = 4.0
        val input = FloatArray((srIn * durIn).toInt())
        var phase = 0.0
        for (i in input.indices) {
            val f = if (i < input.size / 2) 220.0 else 440.0
            phase += 2 * Math.PI * f / srIn
            input[i] = (0.4 * sin(phase)).toFloat()
        }

        val engine = RvcEngine(HubertOnnxFeatureExtractor(contentvec.absolutePath))
        val out = runBlocking {
            engine.convert(
                input = input,
                inputRate = srIn,
                cfg = RvcEngine.Config(
                    modelPath = r!!.file.absolutePath,
                    // round354 双模块: 配对正弦模块走链式 (L35 契约不变)
                    sinModelPath = com.example.kernelsustyleuikit.engine.ModelValidator
                        .pairedSinIfExists(r.file.absolutePath),
                    backend = "cpu",
                ),
            )
        }

        assertEquals("模型原生采样率", 48000, out.sampleRate)
        val dur = out.audio.size.toDouble() / out.sampleRate
        assertTrue("时长 $dur 应≈${durIn}s±0.1 (L35铺窗+去pad)", abs(dur - durIn) <= 0.1)
        assertTrue("输出含非有限值", out.audio.all { it.isFinite() })

        // 阶跃两侧远段取样: [0.5,1.5]s→220区; [2.5,3.5]s→440区
        val a = out.audio.copyOfRange(out.sampleRate / 2, 3 * out.sampleRate / 2)
        val b = out.audio.copyOfRange(5 * out.sampleRate / 2, 7 * out.sampleRate / 2)
        // round400 改用【频带能量】(bandEnergy, ±12Hz 多点 Goertzel 求和) 而非单频相干 Goertzel:
        // 块缝正弦激励相位每块重启 → 相位翻转把相干能量摊到 ±~3Hz 边带, 单频口径会误杀
        // (旧口径能过纯属巧合: 测试音 220/440Hz × 旧块距 0.35s = 77/154 整周期, 相位跳变≡0;
        // 缝淡化改步距 35→32 后 220×0.32=70.4 非整 → 相位跳变暴露, 单频能量塌 50-120×)。
        // 本测试本义=【阶跃位置对齐】判据, 频带能量不受相位连续性影响, 保留原语义。
        val a220 = bandEnergy(a, out.sampleRate, 220.0); val a440 = bandEnergy(a, out.sampleRate, 440.0)
        val b220 = bandEnergy(b, out.sampleRate, 220.0); val b440 = bandEnergy(b, out.sampleRate, 440.0)
        val msg = "step-check: A g220=$a220 g440=$a440 | B g220=$b220 g440=$b440"
        println(msg)
        // 对齐判据 (round400 改【区主导性】口径): 440=220 的二次谐波, "440 后置"的谐波比
        // (g440(B)>3×g440(A)) 对缝淡化/相位边带敏感 (band 口径实测比≈2.4, 谐波泄漏~40%);
        // 真正对齐敏感的是【各区谁主导】— 阶跃提前 → A 区混入 440 (a220/a440 崩),
        // 阶跃滞后 → B 区混入 220 (b440/b220 崩)。实测 A 区主导比稳定≈3.0, B 区≈12000×。
        assertTrue("A区应220主导 (阶跃未提前): g220(A)=$a220 应>2× g440(A)=$a440 · $msg", a220 > 2 * a440)
        assertTrue("B区应440主导 (阶跃未滞后): g440(B)=$b440 应>20× g220(B)=$b220 · $msg", b440 > 20 * b220)
        assertTrue("220能量应前置: g220(A)=$a220 应>3× g220(B)=$b220 · $msg", a220 > 3 * b220)

        // round401 激励相位穿线·观测打印 (不作门槛): 单频相干比被随机激励噪声主导
        // (实测逐跑 1.2-2.0 波动, 未穿线 1.3-1.6 — 无判别力); 穿线的确定性验证在
        // D:\DSH_work\phase0_sin_patch.py (相位链 0.000043°, phase0=0 逐位等价) +
        // chunkBoundarySeamCheck 精确缝位门槛 (稳定)。真机听感为最终判据。
        val a440c = goertzel(a, out.sampleRate, 440.0)
        val b440c = goertzel(b, out.sampleRate, 440.0)
        println("coherence(obs): g440(A)=$a440c g440(B)=$b440c ratio=${b440c / a440c}")
        assertTrue("前段220应为主: g220=$a220 应>g440=$a440 · $msg", a220 > a440)
    }

    /**
     * round362 分块跳过 (随机激励口径): 真 .pth 模板产物的 l_sin_gen 含
     * RandomNormalLike/RandomUniform (噪声+随机相位激励, 模板固有, 非实现引入) →
     * 同参两次运行本就有运行间噪声 (maxDiff≈0.28, 历史 cos≈0.9999 同源)。
     * 判据 = keepTail 尾段差与【同参噪声地板】同量级 (RMS ≤ 3×噪声RMS);
     * 逐位判据由确定性合成模型承担 (RvcEngineE2eTest.engineKeepTailBitExact)。
     * round419 硬化: 随机激励未播种 → 单样本比值口径的分布尾部会误杀 (10 重复校准:
     * 比值 0.92-3.00, 历史一次 3.95 = 尾段高实现×噪声低实现同现) → 改 3 重复取中位,
     * 失败需三连极端; 语义不变 (tail 与 noise 同量级)。
     */
    @Test
    fun engineKeepTailWithinNoiseFloor() {
        val r = converted()
        assumeTrue("转换夹具缺失", r != null)
        val cfg = RvcEngine.Config(
            modelPath = r!!.file.absolutePath,
            sinModelPath = ModelValidator.pairedSinIfExists(r.file.absolutePath),
            backend = "cpu",
            rmsMixRate = 0f, // round424: 本测比较 keepTail 尾段 vs 全量 — changeRms 仅批量路径, 显式关闭
        )
        val engine = RvcEngine(FakeFeatures())
        // 1.5s@16k 窗 (与 LiveConverter 默认 windowSec 一致)
        val win = FloatArray(24000) { i -> (0.4 * sin(2 * Math.PI * 220.0 * i / 16000)).toFloat() }
        val tails = ArrayList<Double>()
        val noises = ArrayList<Double>()
        runBlocking {
            val live = engine.openLive(cfg)
            try {
                repeat(7) { rep ->
                    val full1 = engine.convertWindow(win, cfg, live, keepTailFrames = 0)
                    val full2 = engine.convertWindow(win, cfg, live, keepTailFrames = 0) // 噪声地板
                    val tail = engine.convertWindow(win, cfg, live, keepTailFrames = 50)
                    assertEquals("尾段占比 (body 尾 0.5s / 1.5s)", full1.audio.size / 3, tail.audio.size)
                    val n = tail.audio.size
                    val a = full1.audio.copyOfRange(full1.audio.size - n, full1.audio.size)
                    val b = full2.audio.copyOfRange(full2.audio.size - n, full2.audio.size)
                    var sd = 0.0
                    var sn = 0.0
                    for (i in 0 until n) {
                        val d = (a[i] - tail.audio[i]).toDouble()
                        val e = (a[i] - b[i]).toDouble()
                        sd += d * d
                        sn += e * e
                    }
                    val rmsTail = sqrt(sd / n)
                    val rmsNoise = sqrt(sn / n)
                    tails.add(rmsTail)
                    noises.add(rmsNoise)
                    println("[noise-floor] rep$rep rms(tail vs full)=$rmsTail rms(full1 vs full2)=$rmsNoise")
                    assertTrue("输出有限", tail.audio.all { it.isFinite() })
                }
            } finally {
                engine.closeLive(live)
            }
        }
        val medT = tails.sorted()[tails.size / 2]
        val medN = noises.sorted()[noises.size / 2]
        println("[noise-floor] med(tail)=$medT med(noise)=$medN")
        // round445 重标定 (15 重复实测: 单重复比值 0.46-4.03 中位 1.75; round419 档案
        // 0.92-3.00 + 一次 3.95): 旧 3 重复×3.0 门在"噪声实现整体偏低"的轮次误杀 —
        // 本会话 verify 实测 med 比 3.22 挂过一轮。改 7 重复取中位 + 4.5 门:
        // 覆盖随机尾部; 真回归 (keepTail≠full, 比值 ≫5) 仍拦。语义不变 (同量级)。
        assertTrue(
            "尾段差应与运行间噪声同量级 (tail中位=$medT noise中位=$medN)",
            medT <= 4.5 * medN + 1e-6,
        )
    }

    /**
     * round364 逐跳成本分解 (300ms 指向, 数据先行): 真 contentvec + 真 L35 拆分对,
     * 2.0s@44.1k 输入走产品 convert 全链, onStage 分相计时 (含重采样/高通/f0/Hubert
     * 特征/合成块/后处理) → 下一个优化杠杆 (特征缓存?f0增量?) 的实证依据。
     * 只打印不断言耗时 (机器相关); 断言输出健全。
     */
    @Test
    fun liveHopCostBreakdown() {
        val r = converted()
        assumeTrue("转换夹具缺失", r != null)
        val contentvec = File("D:/DSH_work/contentvec_v2.onnx")
        assumeTrue("contentvec_v2.onnx not found", contentvec.exists())

        val engine = RvcEngine(HubertOnnxFeatureExtractor(contentvec.absolutePath))
        val cfg = RvcEngine.Config(
            modelPath = r!!.file.absolutePath,
            sinModelPath = ModelValidator.pairedSinIfExists(r.file.absolutePath),
            backend = "cpu",
        )
        val srIn = 44100
        val input = FloatArray(srIn * 2) { i -> (0.4 * sin(2 * Math.PI * 220.0 * i / srIn)).toFloat() }
        repeat(2) { warm ->
            val stamps = ArrayList<Pair<String, Long>>()
            val t0 = System.nanoTime()
            val out = runBlocking {
                engine.convert(input, srIn, cfg) { s -> stamps.add(s to ((System.nanoTime() - t0) / 1_000_000)) }
            }
            assertTrue("输出有限", out.audio.all { it.isFinite() })
            // 阶段差分: 每段耗时 = 本stamp - 上一stamp
            val parts = LinkedHashMap<String, Long>()
            var prev = 0L
            for ((stage, at) in stamps) {
                val key = when {
                    stage.startsWith("合成") -> "合成(模型推理)"
                    stage.startsWith("加载") || stage.startsWith("编译") -> "会话(排除)"
                    else -> stage
                }
                parts[key] = (parts[key] ?: 0L) + (at - prev)
                prev = at
            }
            val total = stamps.lastOrNull()?.second ?: 0
            val msg = parts.entries.joinToString(" | ") { "${it.key}=${it.value}ms" }
            println("[hop-cost warm=$warm] total=${total}ms :: $msg")
        }
    }

    /**
     * round368 真形态逐跳实测 (300ms 定盘的 PC 侧证据): 真 contentvec + 真 L35 拆分对,
     * 产品窗/跳 (1.0s窗/0.32s跳/keepTail=32) 连续 3 跳 —
     *  · 缓存生效判据: 第2/3跳特征实喂 < 首跳 (真实提取器帧公式 (N-400)/320+1,
     *    子段提取下标换算是 FeatureCache 的关键假设, 此处真模型实证);
     *  · 逐跳耗时打印 (x64 CPU 口径, 真机以 HopStats/探针为准);
     *  · 输出健全性 (随机激励产物不比逐位, 只比有限/长度)。
     * round419: 缓存现为显式开关 (默认关=质量优先); 本测锁【开启形态】的节量契约
     * (300ms 优化线回归通道)。
     */
    @Test
    fun liveHopRealShapeCostBreakdown() {
        val r = converted()
        assumeTrue("转换夹具缺失", r != null)
        val contentvec = File("D:/DSH_work/contentvec_v2.onnx")
        assumeTrue("contentvec_v2.onnx not found", contentvec.exists())

        val ext = CountingFeatures(HubertOnnxFeatureExtractor(contentvec.absolutePath))
        val engine = RvcEngine(ext)
        val cfg = RvcEngine.Config(
            modelPath = r!!.file.absolutePath,
            sinModelPath = ModelValidator.pairedSinIfExists(r.file.absolutePath),
            backend = "cpu",
            liveFeatureCache = true,
        )
        val s = FloatArray(16000 + 2 * 5120) { i ->
            (0.4 * sin(2 * Math.PI * (220.0 + 0.0005 * i) * i / 16000)).toFloat()
        }
        val live = engine.openLive(cfg)
        try {
            val fed = ArrayList<Int>()
            val msList = ArrayList<Double>()
            for (k in 0 until 3) {
                val w = s.copyOfRange(k * 5120, k * 5120 + 16000)
                val c0 = ext.calls.size
                val t0 = System.nanoTime()
                val out = runBlocking { engine.convertWindow(w, cfg, live, keepTailFrames = 32) }
                msList.add((System.nanoTime() - t0) / 1e6)
                fed.add(ext.calls.drop(c0).sum())
                assertTrue("输出有限 (跳 $k)", out.audio.all { it.isFinite() })
                assertTrue("尾段长度 (跳 $k)", out.audio.size > 0)
            }
            val msg = "hopMs=${msList.joinToString("/") { "%.0f".format(Locale.US, it) }} " +
                "featFed=${fed.joinToString("/")}"
            println("[real-hop] $msg")
            assertTrue("第2跳特征实喂 ${fed[1]} 应 < 首跳 ${fed[0]} (缓存生效) · $msg", fed[1] < fed[0])
            assertTrue("第3跳特征实喂 ${fed[2]} 应 < 首跳 (缓存持续) · $msg", fed[2] < fed[0])
        } finally {
            engine.closeLive(live)
            ext.close()
        }
    }

    /** 特征提取计数包装 (缓存节量判据的数据源) */
    private class CountingFeatures(private val inner: com.example.kernelsustyleuikit.engine.FeatureExtractor) :
        com.example.kernelsustyleuikit.engine.FeatureExtractor {
        val calls = ArrayList<Int>()
        override fun extract(pcm16k: FloatArray): Array<FloatArray> {
            calls.add(pcm16k.size)
            return inner.extract(pcm16k)
        }
        override fun close() = inner.close()
    }

    /**
     * round395 诊断 (用户实测: SM8475 CPU + contentvec_768l12_q8 + shaoyu-xiaoqiu.pth
     * 报"变声未实现+断断续续"): 用户同款文件组合, CPU 实时节奏 (1.0s窗/0.32s跳/keepTail=32)
     * 逐跳复现 — 三判据: ①逐跳耗时 (是否超 320ms 播放节奏=断续机制) ②输出零段
     * (内容性断续) ③变声生效 (输出与输入尾段低相关=已变声)。
     */
    @Test
    fun cpuLiveHopQ8Diagnostic() {
        val r = converted()
        assumeTrue("转换夹具缺失", r != null)
        val q8 = sequenceOf(
            File("C:/Users/Administrator/Desktop/Ty_RVC/tools/Models/contentvec_768l12_q8.onnx"),
            File("D:/DSH_work/contentvec_768l12_q8.onnx"),
        ).firstOrNull { it.isFile }
        assumeTrue("contentvec_768l12_q8.onnx not found", q8 != null)

        val ext = HubertOnnxFeatureExtractor(q8!!.absolutePath)
        val engine = RvcEngine(ext)
        val cfg = RvcEngine.Config(
            modelPath = r!!.file.absolutePath,
            sinModelPath = ModelValidator.pairedSinIfExists(r.file.absolutePath),
            backend = "cpu",
        )
        // 3.16s 测试流: 谐波+幅度调制 (贴近语音结构, f0/特征/激励都有活干)
        val stream = FloatArray(16000 + 3 * 5120) { i ->
            val t = i.toDouble() / 16000
            val env = (0.3 + 0.7 * kotlin.math.sin(2 * Math.PI * 1.7 * t))
            (env * (0.35 * kotlin.math.sin(2 * Math.PI * 190 * t) +
                0.18 * kotlin.math.sin(2 * Math.PI * 380 * t) +
                0.09 * kotlin.math.sin(2 * Math.PI * 570 * t))).toFloat()
        }
        val live = engine.openLive(cfg)
        try {
            for (k in 0 until 3) {
                val w = stream.copyOfRange(k * 5120, k * 5120 + 16000)
                val t0 = System.nanoTime()
                val out = runBlocking { engine.convertWindow(w, cfg, live, keepTailFrames = 32) }
                val ms = (System.nanoTime() - t0) / 1e6

                // ②零段 (连续静音) 检测
                var maxZeroRun = 0
                var run = 0
                for (v in out.audio) {
                    if (kotlin.math.abs(v) < 1e-6f) { run++; if (run > maxZeroRun) maxZeroRun = run } else run = 0
                }
                // ③变声生效: 输出尾段 vs 输入尾段 (16k→48k 对齐) 互相关 — 高相关=没变声
                val inTail = w.copyOfRange(w.size - 32 * 320, w.size)
                val in48 = com.example.kernelsustyleuikit.engine.Dsp.resample(inTail, 16000, 48000)
                val n = minOf(out.audio.size, in48.size)
                var dot = 0.0
                var a2 = 0.0
                var b2 = 0.0
                var rmsOut = 0.0
                for (i in 0 until n) {
                    val a = out.audio[i].toDouble()
                    val b = in48[i].toDouble()
                    dot += a * b; a2 += a * a; b2 += b * b
                    rmsOut += a * a
                }
                val corr = dot / (kotlin.math.sqrt(a2) * kotlin.math.sqrt(b2) + 1e-12)
                println("[cpu-q8-hop k=$k] ${"%.0f".format(Locale.US, ms)}ms out=${out.audio.size} " +
                    "maxZeroRun=$maxZeroRun corr(出,入)=${"%.4f".format(Locale.US, corr)} " +
                    "rmsOut=${"%.4f".format(Locale.US, kotlin.math.sqrt(rmsOut / n))}")
                assertTrue("输出有限 (跳$k)", out.audio.all { it.isFinite() })
                assertTrue("输出含长零段=内容断续 (跳$k): $maxZeroRun", maxZeroRun < 480)
                assertTrue("输出疑似静音=变声未产出 (跳$k)", rmsOut / n > 1e-8)
                assertTrue("输出与输入高相关=变声未生效 (跳$k): corr=$corr", corr < 0.9)
            }
        } finally {
            engine.closeLive(live)
            ext.close()
        }
    }

    /**
     * round398 诊断 (用户补证: 8475 CPU 离线转换也有割裂, 实时更明显):
     * 割裂若在【输出内容】里 → 块边界缝。L35 分块各自合成, 正弦激励 CumSum 相位
     * 每块从 0 起 + 随机激励 → 0.35s 块边界可能相位/噪声跳变。判据: 批量输出的
     * 大跳变位置是否聚在块边界 (0.35k 秒处)。
     * round400: 已加块缝交叉淡化 (SEAM_OVERLAP_FRAMES=3, 步距 35→32) — 本测试作回归门槛。
     */
    @Test
    fun chunkBoundarySeamCheck() {
        val r = converted()
        assumeTrue("转换夹具缺失", r != null)
        val engine = RvcEngine(FakeFeatures())
        val cfg = RvcEngine.Config(
            modelPath = r!!.file.absolutePath,
            sinModelPath = ModelValidator.pairedSinIfExists(r.file.absolutePath),
            backend = "cpu",
        )
        val sr = 44100
        val input = FloatArray(sr * 4) { i ->
            val t = i.toDouble() / sr
            val env = (0.3 + 0.7 * kotlin.math.sin(2 * Math.PI * 1.3 * t))
            (env * (0.35 * kotlin.math.sin(2 * Math.PI * 190 * t) +
                0.18 * kotlin.math.sin(2 * Math.PI * 380 * t))).toFloat()
        }
        val out = runBlocking { engine.convert(input, sr, cfg) }
        val a = out.audio
        // 跳变统计: |x[n]-x[n-1]|, 找 >5×中位 的尖峰位置
        val jumps = ArrayList<Pair<Int, Double>>()
        for (n in 1 until a.size) {
            jumps.add(n to kotlin.math.abs(a[n] - a[n - 1]).toDouble())
        }
        val med = jumps.map { it.second }.sorted()[jumps.size / 2]
        val peaks = jumps.filter { it.second > 5 * med + 1e-4 }.sortedByDescending { it.second }
        // 块边界 (秒): L35=0.35k; 输出48k → 0.35k×48000=16800k 采样
        var onSeam = 0
        for ((n, _) in peaks.take(20)) {
            val posSec = n.toDouble() / out.sampleRate
            val k = posSec / 0.35
            val near = kotlin.math.abs(k - kotlin.math.round(k)) * 0.35
            if (near < 0.02) onSeam++
        }
        // round400 精确缝口径 (旧 0.35k 点阵口径随缝淡化步距 35→32 失效, 且有网格偏移):
        // 由 planChunks 同公式反推块网格 (FakeFeatures 确定性), 直接量【缝位】跳变 vs 全局中位。
        val perFrame = out.sampleRate / 100
        val trim = (cfg.padSec * out.sampleRate).toInt()
        val pLen = (out.audio.size + 2 * trim) / perFrame
        val padFramesF = cfg.padSec * 100f
        val bodyEndI = kotlin.math.ceil((pLen - padFramesF).toDouble()).toInt().coerceAtMost(pLen)
        val segStartI = kotlin.math.floor(padFramesF.toDouble()).toInt()
        val cnt = (bodyEndI - segStartI + 32 - 1) / 32 // round400 步距=hop−3=32
        var sG = (bodyEndI - cnt * 32).coerceAtLeast(0)
        val seamJumps = ArrayList<Double>()
        while (sG < bodyEndI) {
            val n = sG * perFrame - trim // 块 piece 起点 = 缝位 (out.audio 口径)
            if (n in 1 until a.size) {
                seamJumps.add(kotlin.math.abs(a[n] - a[n - 1]).toDouble())
            }
            sG += 32
        }
        val seamJumpMax = seamJumps.maxOrNull() ?: 0.0
        val seamJumpMed = if (seamJumps.isEmpty()) 0.0 else seamJumps.sorted()[seamJumps.size / 2]
        println("[seam] jumps>5xMed=$med peaks=${peaks.size} top20_on_0.35s_seam=$onSeam " +
            "seamJumpMed=$seamJumpMed seamJumpMax=$seamJumpMax/5xMed=${5 * med} " +
            "top6=${peaks.take(6).joinToString { "%.3fs(%.3f)".format(Locale.US, it.first.toDouble() / out.sampleRate, it.second) }}")
        // round411 颤纹量化 (用户实测"声音扭曲"): 块缝混合在混合率 (1/0.32s=3.125Hz) 上调制
        // 包络 → |x| 包络单频解调 = 颤纹深度。测试输入自带 1.3Hz 幅度调制, 4s 窗泄漏到
        // 3.125Hz 频点 (实测≈0.078 为泄漏背景) → 用【邻频背景扣除】取混合率超额:
        //   excess = depth(3.125) − mean(depth(2.725), depth(3.525))
        // 30ms 全幅混合预期超额 ~0.03-0.10; 5ms 微淡化预期 ≪0.02。仅打印 (内容相关, 不设硬门槛)
        fun envDepth(f: Double): Double {
            var re = 0.0
            var im = 0.0
            for (n in a.indices) {
                val t = 2 * Math.PI * (n.toDouble() / out.sampleRate) * f
                val e = kotlin.math.abs(a[n])
                re += e * cos(t)
                im -= e * sin(t)
            }
            val mean = a.fold(0.0) { s, v -> s + kotlin.math.abs(v) } / a.size
            return if (mean > 0) kotlin.math.sqrt(re * re + im * im) * 2 / (a.size * mean) else 0.0
        }
        val dMix = envDepth(1.0 / 0.32)
        val dBg = (envDepth(2.725) + envDepth(3.525)) / 2
        println("[flutter] 3.125Hz深度=$dMix 邻频背景=$dBg 超额=${dMix - dBg} (30ms混合预期超额0.03-0.10)")
        // round411b 块间幅度阶跃直测 (颤纹主源判别): ⚠测试信号自带 1.3Hz 幅度调制,
        // 0.32s 块的 RMS 本就随包络变 10-30% → 此值含内容包络, 只作趋势参考不作判据
        // (A/B 对照时两跑内容相同, 差值仍有效; 绝对值勿解读为块伪影)。
        var stepSum = 0.0
        var stepCnt = 0
        var prevRms = -1.0
        var prevN = -1
        var sB = (bodyEndI - cnt * 32).coerceAtLeast(0)
        while (sB < bodyEndI) {
            val n = sB * perFrame - trim
            if (n in 0..a.size && prevN >= 0 && n > prevN) {
                var acc = 0.0
                for (k in prevN until n) {
                    val v = a[k].toDouble()
                    acc += v * v
                }
                val rms = kotlin.math.sqrt(acc / (n - prevN))
                if (prevRms > 0 && rms > 1e-6) {
                    stepSum += kotlin.math.abs(rms - prevRms) / ((rms + prevRms) / 2)
                    stepCnt++
                }
                prevRms = rms
            }
            if (n >= 0) prevN = n
            sB += 32
        }
        val stepRel = if (stepCnt > 0) stepSum / stepCnt else 0.0
        println("[blocks] 块间RMS阶跃(相对)=${"%.4f".format(Locale.US, stepRel)} (n=$stepCnt; >0.05=颤纹主源在此, 增益匹配可除)")
        assertTrue("输出有限", a.all { it.isFinite() })
        // round409 门槛口径修正: 极值统计被随机激励噪声击穿 (实测逐跑 0.009-0.026 波动,
        // 而内容级跳变 0.057+ — 缝位本就在噪声水平); 改缝位跳变【中位数】抗噪:
        // 修复前缝位跳变普遍 0.09-0.11 (中位≈9×全局中位), 修复后 ≈1-2×; 门槛 5× 分界。
        assertTrue(
            "块缝跳变未收敛: seamJumpMed=$seamJumpMed > 5×med=$med (缝位数=${seamJumps.size})",
            seamJumpMed <= 5 * med + 1e-4,
        )
    }

    /** 假特征提取器 (与 RvcEngineSplitTest 同款): 确定性伪随机 768 维 */
    private class FakeFeatures : com.example.kernelsustyleuikit.engine.FeatureExtractor {
        override fun extract(pcm16k: FloatArray): Array<FloatArray> {
            val frames = pcm16k.size / 320
            return Array(frames) { i ->
                FloatArray(768) { d -> (((i * 31 + d * 17) % 100) - 50) / 250f }
            }
        }
    }

    @Test
    fun convertRejectsNonPthGarbage() {
        val kit = listOf("src/main/assets/pthkit.zip", "C:/Users/Administrator/Desktop/Ty_RVC/app/src/main/assets/pthkit.zip")
            .map { File(it) }.firstOrNull { it.isFile }
        assumeTrue("pthkit.zip missing", kit != null)
        val garbage = File.createTempFile("garbage", ".pth")
        try {
            garbage.writeBytes(ByteArray(1024) { (it % 251).toByte() })
            val out = File(garbage.parentFile, "garbage_out.onnx")
            try {
                val ex = runCatching { PthConverter.convert(garbage, kit!!, out) {} }.exceptionOrNull()
                assertNotNull("垃圾文件应转换失败", ex)
                println("rejected: ${ex!!.message}")
            } finally {
                out.delete()
            }
        } finally {
            garbage.delete()
        }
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
     * 窄带能量 (相位稳健): f0±12Hz 每 2Hz 一点 Goertzel 求和。
     * round400: 块缝正弦激励相位每块重启 → 相位翻转把相干能量摊到 ±~3Hz 边带,
     * 单频 Goertzel 会把"相位不连贯"误判成"能量缺失"; 频带求和只看能量所在, 不看相位。
     */
    private fun bandEnergy(x: FloatArray, sr: Int, f0: Double): Double {
        var sum = 0.0
        var f = f0 - 12
        while (f <= f0 + 12) {
            sum += goertzel(x, sr, f)
            f += 2.0
        }
        return sum
    }

    private fun flatten(v: Any?): FloatArray = when (v) {
        is FloatArray -> v
        is Array<*> -> {
            var total = 0
            for (x in v) total += flatten(x).size
            val out = FloatArray(total)
            var k = 0
            for (x in v) {
                val f = flatten(x)
                f.copyInto(out, k)
                k += f.size
            }
            out
        }
        else -> FloatArray(0)
    }
}
