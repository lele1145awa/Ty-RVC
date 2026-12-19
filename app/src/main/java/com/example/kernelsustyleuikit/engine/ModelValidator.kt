package com.example.kernelsustyleuikit.engine

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * RVC 整模型导入校验 (纯 JVM, 从 ModelRepository 抽出以便单测 — 原逻辑逐字迁移):
 *  1) 输入集合 == 标准 RVC v2 五输入 或 pthkit流式模板三输入 (round326 MicMask移植, 缺一不可, 多一不收)
 *  2) CPU 试运行 (标准 T=256 / 流式 T=100): INT64 先试, 类型不符退 INT32 (两类导出都过)
 *  3) 采样率: 标准由输出反推 (perFrame × 100Hz); 流式模板输出只覆盖窗口末35帧 →
 *    反推有歧义 → 必须由调用方传 knownSampleRate (.pth转换流程从 config 得知)
 * 抛 [ValidationException] (信息与原 ModelImportException 完全一致, 由 repository 包装)。
 */
object ModelValidator {

    class ValidationException(message: String) : Exception(message)

    data class Validation(
        val sampleRate: Int,
        val inputNames: List<String>,
        val outputNames: List<String>,
    )

    /** 标准 RVC v2 五输入 (export_onnx 追踪 forward 形参名) */
    val EXPECTED_INPUTS = setOf("phone", "phone_lengths", "pitch", "sid", "nsff0")
    /** pthkit 流式模板三输入 (MicMask PthConvert 产物, f0 名=pitchf, 无 lengths/sid) */
    val STREAM_INPUTS = setOf("phone", "pitch", "pitchf")
    /** 拆分主模型 (双模块, round350) 标准四件: 第5输入=正弦激励边界张量 (l_sin_gen 切分, 名不固定) */
    val SPLIT_BASE_INPUTS = setOf("phone", "phone_lengths", "pitch", "sid")

    /** 配对正弦模块路径约定: <stem>.sin.onnx (与主模型同目录) */
    fun pairedSinPath(modelPath: String): String = modelPath.removeSuffix(".onnx") + ".sin.onnx"

    /** 仅当配对正弦模块文件真实存在时返回其路径 (引擎/校验自动配对用) */
    /**
     * round523 (goal②): F0 模型类型识别 — rmvpe / fcpe。
     * round525 插话修 (用户: 导入 rmvpe.onnx 报"无张量输入") — 原按 inputInfo
     * TensorInfo 形状判定在该模型上 cast 失败 (ORT Java NodeInfo 包装差异), 改为
     * 【行为试探】: 各用其提取器试跑 1s 静音, 跑通即认 (与导入冒烟语义统一);
     * 结果按路径缓存 (createF0Provider/acquireF0 每次转换都会调, 不重复加载)。
     */
    private val f0KindCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun detectF0Kind(modelPath: String): String {
        f0KindCache[modelPath]?.let { return it }
        val kinds = listOf(
            "rmvpe" to { com.example.kernelsustyleuikit.engine.RmvpeF0Extractor(modelPath) },
            "fcpe" to { com.example.kernelsustyleuikit.engine.FcpeF0Extractor(modelPath) },
        )
        for ((kind, make) in kinds) {
            val ok = runCatching {
                val ext = make()
                try {
                    ext.extract(FloatArray(16000))
                } finally {
                    ext.close()
                }
            }.isSuccess
            if (ok) {
                f0KindCache[modelPath] = kind
                return kind
            }
        }
        throw IllegalArgumentException("F0 模型无张量输入")
    }

    fun pairedSinIfExists(modelPath: String): String? {
        val p = pairedSinPath(modelPath)
        return if (java.io.File(p).isFile) p else null
    }

    /**
     * round423: 量化图检测 (Q/DQ 签名流式扫描) — ONNX protobuf 的算子类型明文存储,
     * INT8/QDQ 导出含 QuantizeLinear/DequantizeLinear 节点 (q8 contentvec 实测 857 Q/DQ)。
     * 依据 0.0.174-0.0.180 调查: 量化内容模型引入块阶跃颤音/纹理失真 (特征级 6×、
     * 端到端块阶跃 1.6×/颤动 6×、实时跳界台阶 3.3×→全精度 2.4×) — 转换页警示换全精度。
     */
    fun isQuantizedGraph(path: String): Boolean {
        val f = java.io.File(path)
        if (!f.isFile || f.length() < 16) return false
        java.io.FileInputStream(f).use { ins ->
            val buf = ByteArray(1 shl 20)
            var carry = ""
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                val s = carry + String(buf, 0, n, Charsets.ISO_8859_1)
                if (s.contains("QuantizeLinear") || s.contains("DequantizeLinear")) return true
                carry = s.takeLast(16) // 签名最长17字节 → 留16字节重叠防跨块截断
            }
        }
        return false
    }
    const val DUMMY_FRAMES = 256
    const val STREAM_DUMMY_FRAMES = 100
    const val FEATURE_DIM = 768

    /** RVC 内容帧率: hubert 50Hz × 2 = 100Hz → 每帧采样 × 100 = 采样率 */
    const val FRAME_RATE_HZ = 100

    /** 校验通过返回采样率与输入输出名 */
    fun validate(path: String, onStage: (String) -> Unit, knownSampleRate: Int = 0, sinPath: String? = null): Validation {
        onStage("校验模型结构…")
        val env = OrtEnvironment.getEnvironment()
        try {
            env.createSession(path).use { session ->
                val ins = session.inputNames.toList()
                val outs = session.outputNames.toList()
                val inSet = ins.toSet()

                // 拆分主模型 (round350/352): 标准件子集 + 1..N 个非标准名 (=切割集张量,
                // 探针对=1 切边 / 模板派生对=5 切边) 且无 f0 声明
                val extras = inSet - EXPECTED_INPUTS - STREAM_INPUTS
                val isSplit = extras.isNotEmpty() &&
                    inSet.containsAll(setOf("phone", "pitch")) &&
                    "nsff0" !in inSet && "pitchf" !in inSet
                val boundaryNames = if (isSplit) extras.toList() else emptyList()

                val isStream = when {
                    isSplit -> false
                    inSet == STREAM_INPUTS -> true
                    inSet == EXPECTED_INPUTS -> false
                    else -> {
                        val missing = EXPECTED_INPUTS - inSet
                        val extra = inSet - EXPECTED_INPUTS
                        if (missing.isNotEmpty()) {
                            throw ValidationException(
                                "输入不兼容: 缺少 ${missing.joinToString()}。" +
                                    "需要标准 RVC v2 输入 (${EXPECTED_INPUTS.joinToString()}) 或 .pth转换模板输入 " +
                                    "(${STREAM_INPUTS.joinToString()})，实际: ${ins.joinToString()}"
                            )
                        }
                        throw ValidationException("输入不兼容: 存在未知输入 ${extra.joinToString()}")
                    }
                }
                if (outs.isEmpty()) throw ValidationException("模型没有任何输出")

                onStage("试运行校验 (CPU)…")
                var splitFrames = DUMMY_FRAMES
                var isTplSplit = false
                val audio = when {
                    isSplit -> {
                        // 配对正弦模块: 显式 sinPath 优先, 否则 <stem>.sin.onnx 自动配对
                        val sin = sinPath ?: pairedSinIfExists(path)
                            ?: throw ValidationException(
                                "拆分主模型需要配对正弦模块 (置于同目录 ${pairedSinPath(path).substringAfterLast('/')}, " +
                                    "或在导入流程指定) — 输入含切割集张量 ${boundaryNames.joinToString()}"
                            )
                        // 模板派生拆分 (无 lengths/sid) = L35 输出 → 采样率反推有歧义, 与流式模板同规则
                        isTplSplit = "phone_lengths" !in inSet && "sid" !in inSet
                        if (isTplSplit && knownSampleRate !in 16000..192000) {
                            throw ValidationException(
                                "模板派生拆分模型需要已知采样率 (L35 输出反推有歧义), 实际: $knownSampleRate"
                            )
                        }
                        // 帧数按模型声明 (探针对=256 / pthkit模板对=100) — dummy 与 perFrame 同源
                        splitFrames = (session.inputInfo["pitch"]?.info as? ai.onnxruntime.TensorInfo)
                            ?.shape?.getOrNull(1)?.toInt()?.takeIf { it > 0 } ?: DUMMY_FRAMES
                        runDummySplit(env, session, sin, boundaryNames, splitFrames)
                    }
                    isStream -> runDummyStream(env, session)
                    else -> runDummy(env, session)
                }
                if (audio.isEmpty()) throw ValidationException("模型试运行输出为空")

                if (isStream) {
                    // 流式模板: 输出=窗口末35帧, 由输出尺寸反推采样率有歧义 (16800=35×480 或 168×100)
                    if (knownSampleRate !in 16000..192000) {
                        throw ValidationException(
                            "流式模板模型需要已知采样率 (由 .pth 转换流程提供), 实际: $knownSampleRate"
                        )
                    }
                    return Validation(
                        sampleRate = knownSampleRate,
                        inputNames = ins,
                        outputNames = outs,
                    )
                }

                val perFrame = audio.size / (if (isSplit) splitFrames else DUMMY_FRAMES)
                if (perFrame <= 0) {
                    throw ValidationException("输出长度异常: ${audio.size} 采样 < ${DUMMY_FRAMES} 帧")
                }

                return Validation(
                    sampleRate = if (isTplSplit) knownSampleRate else perFrame * FRAME_RATE_HZ,
                    inputNames = ins,
                    outputNames = outs,
                )
            }
        } catch (e: ValidationException) {
            throw e
        } catch (e: Throwable) {
            throw ValidationException("模型校验失败: ${onnxFormatHint(e.message ?: e.javaClass.simpleName)}")
        }
    }

    /**
     * 非ONNX文件 (.pth/safetensors/改了扩展名的.pth) 的原始ORT报错太工程化 → 补一句人话。
     * round319用户实测: shaoyu-xiaoqiu.pth 改名.onnx 导入 → INVALID_PROTOBUF/Protobuf parsing
     * failed (服务器实测三种伪文件bytes/zip头/pickle头均报同款错, 条件可断言)。
     */
    fun onnxFormatHint(raw: String): String =
        if (raw.contains("Protobuf parsing failed") || raw.contains("INVALID_PROTOBUF"))
            "$raw ← 这不是有效的ONNX: RVC常见模型是.pth(PyTorch), 改扩展名没用 — " +
                "本应用按BYO契约只收ONNX, 请先从.pth导出ONNX再导入"
        else raw

    /** 造标准 dummy 输入试跑一次; 整数输入 INT64 失败且疑似类型问题时退 INT32 */
    /**
     * 拆分双模块 dummy 试跑 (round350/352): sin(nsff0)→切割集(多张量按名)→core;
     * 与整图同随机种子 → 输出量级可比; 验证切割契约接线。
     */
    private fun runDummySplit(env: OrtEnvironment, core: OrtSession, sinPath: String, boundary: List<String>, frames: Int): FloatArray {
        val first = runCatching { executeDummySplit(env, core, sinPath, boundary, int64 = true, frames = frames) }
        first.getOrNull()?.let { return it }
        val firstMsg = first.exceptionOrNull()?.message ?: "unknown"
        if (looksLikeTypeMismatch(firstMsg)) {
            return runCatching { executeDummySplit(env, core, sinPath, boundary, int64 = false, frames = frames) }.getOrElse {
                throw ValidationException("试运行失败: ${it.message ?: it.javaClass.simpleName}")
            }
        }
        throw ValidationException("试运行失败: $firstMsg")
    }

    private fun executeDummySplit(env: OrtEnvironment, core: OrtSession, sinPath: String, boundary: List<String>, int64: Boolean, frames: Int): FloatArray {
        val t = frames
        val rng = java.util.Random(42)
        val phone = FloatArray(t * FEATURE_DIM) { (rng.nextGaussian() * 0.1).toFloat() }
        val pitch = IntArray(t) { rng.nextInt(256) }
        val nsff0 = FloatArray(t) { 80f + rng.nextFloat() * 300f }

        env.createSession(sinPath).use { sin ->
            // 正弦模块输入名: 探针对=nsff0 / pthkit模板对=pitchf (round354) — 单 f0 输入皆可
            if (!sin.inputNames.any { it == "nsff0" || it == "pitchf" }) {
                throw ValidationException("正弦模块输入应含 nsff0/pitchf, 实际: ${sin.inputNames.joinToString()}")
            }
            val sinIn = sin.inputNames.first { it != "phase0" }
            val sinFeeds = LinkedHashMap<String, OnnxTensor>()
            var sinRes: OrtSession.Result? = null
            try {
                sinFeeds[sinIn] = floatTensor(env, nsff0, longArrayOf(1, t.toLong()))
                // round401: 新 sin 模板带 phase0 (相位穿线) — 试跑喂 0, 缺喂 ORT 会报 Missing Input
                if ("phase0" in sin.inputNames.toSet()) {
                    sinFeeds["phase0"] = floatTensor(env, floatArrayOf(0f), longArrayOf(1))
                }
                sinRes = sin.run(sinFeeds)
                if (sinRes.size() == 0) throw ValidationException("正弦模块试运行没有输出")
                val outNames = sin.outputNames.toList()
                val feeds = LinkedHashMap<String, OnnxTensor>()
                try {
                    val coreNames = core.inputNames.toSet()
                    feeds["phone"] = floatTensor(env, phone, longArrayOf(1, t.toLong(), FEATURE_DIM.toLong()))
                    // 按声明喂 (模板派生 core 无 lengths/sid — 多喂即 ORT 报错 round354)
                    if ("phone_lengths" in coreNames) feeds["phone_lengths"] = intTensor(env, intArrayOf(t), longArrayOf(1), int64)
                    feeds["pitch"] = intTensor(env, pitch, longArrayOf(1, t.toLong()), int64)
                    if ("sid" in coreNames) feeds["sid"] = intTensor(env, intArrayOf(0), longArrayOf(1), int64)
                    for (b in boundary) {
                        val oi = outNames.indexOf(b)
                        if (oi < 0) throw ValidationException("正弦模块缺少切割张量输出: $b")
                        feeds[b] = sinRes[oi] as OnnxTensor
                    }
                    core.run(feeds).use { res ->
                        if (res.size() == 0) throw ValidationException("模型试运行没有输出")
                        return flatten(res[0].value)
                    }
                } finally {
                    boundary.forEach { feeds.remove(it) }
                    feeds.values.forEach { it.close() }
                }
            } finally {
                try { sinRes?.close() } catch (_: Throwable) {}
                sinFeeds.values.forEach { it.close() }
            }
        }
    }

    private fun runDummy(env: OrtEnvironment, session: OrtSession): FloatArray {
        val first = runCatching { executeDummy(env, session, int64 = true) }
        first.getOrNull()?.let { return it }
        val firstMsg = first.exceptionOrNull()?.message ?: "unknown"
        if (looksLikeTypeMismatch(firstMsg)) {
            return runCatching { executeDummy(env, session, int64 = false) }.getOrElse {
                throw ValidationException("试运行失败: ${it.message ?: it.javaClass.simpleName}")
            }
        }
        throw ValidationException("试运行失败: $firstMsg")
    }

    private fun looksLikeTypeMismatch(msg: String): Boolean {
        val m = msg.lowercase()
        return m.contains("data type") || m.contains("datatype") ||
            m.contains("int32") || m.contains("int64") || m.contains("type mismatch")
    }

    private fun executeDummy(env: OrtEnvironment, session: OrtSession, int64: Boolean): FloatArray {
        val t = DUMMY_FRAMES
        val rng = java.util.Random(42)
        val phone = FloatArray(t * FEATURE_DIM) { (rng.nextGaussian() * 0.1).toFloat() }
        val pitch = IntArray(t) { rng.nextInt(256) }
        val nsff0 = FloatArray(t) { 80f + rng.nextFloat() * 300f }

        val feeds = LinkedHashMap<String, OnnxTensor>()
        try {
            feeds["phone"] = floatTensor(env, phone, longArrayOf(1, t.toLong(), FEATURE_DIM.toLong()))
            feeds["phone_lengths"] = intTensor(env, intArrayOf(t), longArrayOf(1), int64)
            feeds["pitch"] = intTensor(env, pitch, longArrayOf(1, t.toLong()), int64)
            feeds["sid"] = intTensor(env, intArrayOf(0), longArrayOf(1), int64)
            feeds["nsff0"] = floatTensor(env, nsff0, longArrayOf(1, t.toLong()))
            session.run(feeds).use { res ->
                if (res.size() == 0) throw ValidationException("模型试运行没有输出")
                return flatten(res[0].value)
            }
        } finally {
            feeds.values.forEach { it.close() }
        }
    }

    /** 流式模板 dummy 试跑: 三输入固定100帧窗口, pitch=int64 (模板契约) */
    private fun runDummyStream(env: OrtEnvironment, session: OrtSession): FloatArray {
        val t = STREAM_DUMMY_FRAMES.toLong()
        val rng = java.util.Random(42)
        val phone = FloatArray(t.toInt() * FEATURE_DIM) { (rng.nextGaussian() * 0.1).toFloat() }
        val pitch = LongArray(t.toInt()) { rng.nextInt(120).toLong() }
        val pitchf = FloatArray(t.toInt()) { 80f + rng.nextFloat() * 300f }

        val feeds = LinkedHashMap<String, OnnxTensor>()
        try {
            feeds["phone"] = floatTensor(env, phone, longArrayOf(1, t, FEATURE_DIM.toLong()))
            feeds["pitch"] = longTensor(env, pitch, longArrayOf(1, t))
            feeds["pitchf"] = floatTensor(env, pitchf, longArrayOf(1, t))
            session.run(feeds).use { res ->
                if (res.size() == 0) throw ValidationException("模型试运行没有输出")
                return flatten(res[0].value)
            }
        } finally {
            feeds.values.forEach { it.close() }
        }
    }

    private fun longTensor(env: OrtEnvironment, data: LongArray, shape: LongArray): OnnxTensor {
        val buf = ByteBuffer.allocateDirect(data.size * 8).order(ByteOrder.nativeOrder()).asLongBuffer()
        buf.put(data)
        buf.rewind()
        return OnnxTensor.createTensor(env, buf, shape)
    }

    private fun floatTensor(env: OrtEnvironment, data: FloatArray, shape: LongArray): OnnxTensor {
        val buf = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        buf.put(data).rewind()
        return OnnxTensor.createTensor(env, buf, shape)
    }

    private fun intTensor(env: OrtEnvironment, data: IntArray, shape: LongArray, int64: Boolean): OnnxTensor {
        return if (int64) {
            val buf = ByteBuffer.allocateDirect(data.size * 8).order(ByteOrder.nativeOrder()).asLongBuffer()
            for (x in data) buf.put(x.toLong())
            buf.rewind()
            OnnxTensor.createTensor(env, buf, shape)
        } else {
            val buf = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asIntBuffer()
            buf.put(data).rewind()
            OnnxTensor.createTensor(env, buf, shape)
        }
    }

    /** 任意层级输出递归展平 */
    private fun flatten(v: Any?): FloatArray = when (v) {
        is FloatArray -> v
        is IntArray -> FloatArray(v.size) { v[it].toFloat() }
        is LongArray -> FloatArray(v.size) { v[it].toFloat() }
        is DoubleArray -> FloatArray(v.size) { v[it].toFloat() }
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
