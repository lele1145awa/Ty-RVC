package com.example.kernelsustyleuikit.engine

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 内容特征提取 (RVC v2): 16kHz 单声道波形 → [T@50Hz][768]。
 * 引擎随后按 pipeline 语义做最近邻 ×2 上采样到 100Hz (帧复制)。
 * 实现必须内置其导出图要求的归一化 (如 contentvec/HuBERT 的 do_normalize)。
 */
interface FeatureExtractor {
    /** @return [T@50Hz][768] 的帧特征 */
    fun extract(pcm16k: FloatArray): Array<FloatArray>

    fun close() {}
}

/**
 * 基于 HuBERT/ContentVec ONNX 的提取器。
 *
 * ⚠ 输入语义与 rvc_src/vc/pipeline.py 参考管线一致: **16k 原始波形直入模型, 不做归一化**
 * (pipeline 中 extract_hubert_features 直接喂 audio0; mean/var 归一化仅在个别部署里出现,
 *  若所用导出图确实需要可开 normalize — transformers do_normalize: (x-mean)/sqrt(var+eps))。
 * 输入名自动选择: 指定名 > "input_values" > 模型第一个输入; 输出取第一个张量 [1,T,768]。
 */
class HubertOnnxFeatureExtractor(
    modelPath: String,
    private val inputName: String? = null,   // null/未命中 → 自动取模型第一个输入
    private val outputName: String? = null,
    private val normalize: Boolean = false,  // 参考管线: 波形直入, 默认不归一化
    private val normalizeEps: Float = 1e-5f,
    private val cpuThreads: Int = 0,         // round520: 0=自动(核心数 2-8), 1..8 强制
) : FeatureExtractor {

    private val env = OrtEnvironment.getEnvironment()
    // round359: 多线程 (300ms 优化一环) — Hubert 自注意力是真特征链大头,
    // ORT createSession 默认单线程 → ARM 8核闲置 (与 RvcEngine cpu 后端同策略)
    // round442 (目标③ 内存压力下药 #2): 会话惰性化 — 首次 extract 才加载 377MB 会话。
    // 实时路径由此变成"先 openLive(HTP 编译) 后开 hubert", 编译期峰值内存不再叠加 hubert。
    private val sessionLazy = lazy {
        val opts = OrtSession.SessionOptions()
        opts.setIntraOpNumThreads(
            if (cpuThreads > 0) cpuThreads
            else Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
        )
        opts.setInterOpNumThreads(1)
        env.createSession(modelPath, opts)
    }
    private val session by sessionLazy

    @Volatile
    private var closed = false

    private val resolvedInput: String by lazy {
        val names = session.inputNames.toList()
        when {
            names.isEmpty() -> throw IllegalStateException("内容模型没有输入")
            inputName != null && inputName in names -> inputName
            "input_values" in names -> "input_values"
            else -> names.first()
        }
    }

    override fun extract(pcm16k: FloatArray): Array<FloatArray> {
        if (pcm16k.isEmpty()) return emptyArray()

        val x = if (normalize) {
            var sum = 0.0
            var sumSq = 0.0
            for (v in pcm16k) {
                sum += v
                sumSq += v.toDouble() * v
            }
            val mean = sum / pcm16k.size
            val variance = sumSq / pcm16k.size - mean * mean
            val inv = (1.0 / kotlin.math.sqrt(variance + normalizeEps)).toFloat()
            FloatArray(pcm16k.size) { ((pcm16k[it] - mean) * inv).toFloat() }
        } else {
            pcm16k
        }

        val buf = ByteBuffer.allocateDirect(x.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        buf.put(x)
        buf.rewind()
        OnnxTensor.createTensor(env, buf, longArrayOf(1, x.size.toLong())).use { input ->
            // round387: transformers 系导出带 attention_mask (如 contentvec_768l12_q8) —
            // 图声明了就必须喂【全1 mask】(与 HF 前向一致), 缺喂则图内 Shape 节点
            // 直接 ORT_FAIL "Missing Input: attention_mask"。dtype 按声明 (int64/int32)。
            var mask: OnnxTensor? = null
            try {
                val feeds = LinkedHashMap<String, OnnxTensor>()
                feeds[resolvedInput] = input
                if ("attention_mask" in session.inputNames) {
                    val type = (session.inputInfo["attention_mask"]?.info as? ai.onnxruntime.TensorInfo)?.onnxType
                    mask = if (type?.name == "INT32") {
                        val m = IntArray(x.size) { 1 }
                        val mb = ByteBuffer.allocateDirect(m.size * 4).order(ByteOrder.nativeOrder()).asIntBuffer()
                        mb.put(m)
                        mb.rewind()
                        OnnxTensor.createTensor(env, mb, longArrayOf(1, x.size.toLong()))
                    } else {
                        val m = LongArray(x.size) { 1L }
                        val mb = ByteBuffer.allocateDirect(m.size * 8).order(ByteOrder.nativeOrder()).asLongBuffer()
                        mb.put(m)
                        mb.rewind()
                        OnnxTensor.createTensor(env, mb, longArrayOf(1, x.size.toLong()))
                    }
                    feeds["attention_mask"] = mask
                }
                session.run(feeds).use { res ->
                    val tensor = if (outputName != null) res[outputName] else res[0]
                    @Suppress("UNCHECKED_CAST")
                    val out = (tensor as OnnxTensor).value as Array<Array<FloatArray>>
                    if (out.isEmpty()) return emptyArray()
                    return out[0]
                }
            } finally {
                try { mask?.close() } catch (_: Throwable) {}
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        if (!sessionLazy.isInitialized()) return // 从未提取过 → 不为关而加载 377MB
        try {
            session.close()
        } catch (_: Throwable) {
        }
    }
}
