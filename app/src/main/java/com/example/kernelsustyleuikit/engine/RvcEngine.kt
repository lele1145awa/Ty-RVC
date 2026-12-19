package com.example.kernelsustyleuikit.engine

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

private const val FEATURE_DIM = 768

// ---- pthkit 流式模板契约 (MicMask L35, round326移植): 输入100帧窗口, 输出=窗口末35帧 ----
// (65帧过去上下文; 依据 MicMask LiveRvc 注释"只合成最后0.35s/输出与窗口末端对齐", 16800样本@48k实测)
private const val STREAM_TEMPLATE_HOP = 35

/** round400 块缝交叉淡化 (修"转换割裂"): 流式契约相邻块输出重叠帧数 — 步距 hop−N, 重叠区淡入淡出 */
private const val SEAM_OVERLAP_FRAMES = 3
private const val FILE_STREAM_STEP = 16
private const val FILE_STREAM_LEAD = 4

// round432 edgeTrim (块缘剃除拼接, 【已证伪·保留作实验通道】): 块相位剖面曾显示块缘粗糙,
// 但 A/B 实测整体谱平坦度仅 -1% (0.0396→0.0391) — 逐帧粗糙度时间序列 base2~etrim 相关
// 0.868 = 粗糙度锁【内容】(音节过渡段), "块缘"实为音节节律在分箱中的对齐巧合。
// 真实沙音杠杆 = z 噪声关断 (-33%, 见 PthConverter z 噪声系数)。默认关, 不启用。
private const val EDGE_TRIM_H = 7
private const val EDGE_TRIM_T = 10
private const val EDGE_TRIM_FADE_OV = 2

/**
 * round411 缝淡化长度 (5ms@48k): 只为去点击, 不做长混合 —
 * 用户实测 0.0.172 "声音扭曲/怪怪的" 定因为 30ms 全幅混合每 32 帧一次 =
 * 3.1Hz 周期颤纹 (两个不同上下文实现的合唱混合)。round401 相位穿线后块间
 * 基频相位已连续 (缝位跳变≈内容噪声水平), 只需 5ms 微淡化兜底细小错配 →
 * 颤纹成分降 ~6 倍。重叠区 (3 帧) 保留给淡化取样, 多余部分直接新块覆盖。
 */
private fun seamFadeSamples(modelRate: Int): Int = (modelRate / 200).coerceAtLeast(24)

// ---- 内容特征分段提取参数 (长音频防注意力T² OOM; const只能在顶层/对象内, 不能作class成员) ----
private const val FEATURE_STRIDE = 320
private const val WHOLE_EXTRACT_MAX_SAMPLES = FEATURE_STRIDE * 4096 // ≈81.9s (T=4096 → ≈1.07GB 上限)
private const val SEGMENT_SAMPLES = 320_000 // 20s (320 倍数 ✓)
private const val SEGMENT_OVERLAP_SAMPLES = 32_000 // 2s ✓

/**
 * RVC 整模型转换引擎 (Plan B 主链路), 语义对齐 rvc_src/infer/vc/pipeline.py:
 *  输入音频 → 16kHz → 48Hz高通(filtfilt) → 反射pad → f0(coarse→pitch, Hz→nsff0)
 *  → 内容特征(50Hz)最近邻×2→100Hz → 分块推理 (静态模型按固定帧数自适应切块;
 *    动态模型走 chunkT+上下文窗, 切片拼接) → HTP/CPU 推理
 *  → 去pad → 按设置重采样输出。
 *
 * 整数输入 dtype: 先按 RVC 标准导出 INT64 试跑, 类型不符自动退 INT32 (本项目拆分导出)。
 * WAV 写出时的峰值归一化在 [WavIo.write] 内完成 (与 pipeline 尾部一致)。
 */
class RvcEngine(
    private val features: FeatureExtractor?,
    /** round426: 可插拔 f0 源 (rmvpe 金标准); null=内置 YIN 回退 */
    private val f0Provider: F0Provider? = null,
) {

    class EngineException(message: String) : Exception(message)

    data class Config(
        val modelPath: String,
        // 双模块拆分 (round349, HTP 数值修复形态): 正弦激励模块路径 — 与主模型在
        // l_sin_gen 边界张量处配对链式执行 (sin: nsff0→激励; core: 特征+激励→audio)。
        // null=单模型 (整图) 老路径。两机探针实测: 拆分形态 HTP 数值正确且达标。
        val sinModelPath: String? = null,
        val chunkT: Int = 256,         // 每块帧数 (100Hz 帧)
        // round520 (设置项): CPU 线程数 (ORT intra-op) — 0=自动(核心数 2-8), 1..8 强制
        val cpuThreads: Int = 0,
        val backend: String = "cpu",   // "cpu" (默认, 数值可靠) | "htp" (拆分对正常 sin恒CPU; 整图 l_sin_gen 崩, round374/379)
        val fp16: String = "",         // "" 默认(不传键) | "1" | "0"
        val burst: Boolean = true,
        val outputSampleRate: Int = 0, // 0 = 模型原生采样率
        val sid: Int = 0,
        val f0UpKey: Int = 0,
        val padSec: Float = 0.5f,      // 反射 pad 秒数 (输入/输出两端)
        // round424: 输出响度包络跟随输入 (参考管线 change_rms, WebUI rms_mix_rate 默认 0.25):
        // 输出包络 75% 跟随输入说话人自然起伏 — 缺此项时输出动态=模型自身 (块率起伏/
        // 波浪感 = 用户"颤/滚"听感的直接嫌疑)。0=关闭; 仅批量转换路径生效。
        val rmsMixRate: Float = 0.25f,
        // round419: 实时特征缓存开关 — 默认 false (质量优先)。round418 A/B 定谳: 缓存的
        // 复用/子段提取特征拼接缝恰落发声边界 (播出区末 10ms 用 T≈12 子段特征) →
        // 跳界包络台阶 15.6×背景; 禁用后 3.5×。true = round367 性能形态 (特征省 ~60%,
        // 300ms 优化线的回归通道; 代价为跳界台阶)。
        val liveFeatureCache: Boolean = false,
        // round432: 块缘剃除拼接 (edgeTrim) — 实验证伪 (整体粗糙度仅 -1%, 粗糙度锁内容非块缘),
        // 默认关保留作实验通道; 真实沙音杠杆 = z 噪声关断 (-33%)。
        val edgeTrim: Boolean = false,
        // round442 (目标③ 产品回退之谜·内存压力下药 #2): 批量路径特征/f0 提取完毕即释放
        // 提取器会话 (hubert 377MB) — 让 core 的 HTP 编译发生在峰值内存最低点。产品把
        // hubert 开到 finally 才关, 恰在编译时刻占着最大头; 探针逐会话开关所以两机可跑。
        // 仅批量 (keepOpen==null) 生效; 实时窗路靠提取器惰性会话 (编译先于 hubert 开启)。
        val releaseExtractorAfterFeatures: Boolean = false,
        val reportTiming: Boolean = false,
        val mainProfilePrefix: String? = null,
        val mainProfileBlockLimit: Int? = null,
    )

    /**
     * phaseEnd (round401 激励相位穿线): 输出段末帧的全局累积相位 (cycles, frac) —
     * 实时路径把上一跳的 phaseEnd 作为下一跳 phaseStart 接力, 块/跳间正弦激励相位连续。
     */
    data class ConversionResult(val audio: FloatArray, val sampleRate: Int, val phaseEnd: Double = 0.0)

    suspend fun convert(
        input: FloatArray,
        inputRate: Int,
        cfg: Config,
        onStage: (String) -> Unit = {},
    ): ConversionResult = withContext(Dispatchers.Default) {
        convertInternal(input, inputRate, cfg, onStage)
    }

    private suspend fun convertInternal(
        input: FloatArray,
        inputRate: Int,
        cfg: Config,
        onStage: (String) -> Unit,
        /** 实时路径传入常驻会话:复用不关闭 (待办7第③步); null=批量,本次开本次关 */
        keepOpen: OpenedSession? = null,
        /** >0=只保留输出尾部该帧数(100Hz帧, 实时消费尾段); 0=全量 (批量/探针) */
        keepTailFrames: Int = 0,
        /** round401: 本窗帧0的全局累积相位 (cycles) — 块激励初相从它穿线 (默认0=批量单窗) */
        phaseStart: Double = 0.0,
        /** round417: 相位接力推进帧数 (窗口内容前移帧数=hopSec×100); 0=沿用 keepTailFrames 兼容旧调用 */
        phaseShiftFrames: Int = 0,
    ): ConversionResult {
        if (input.isEmpty()) throw EngineException("输入音频为空")
        val extractor = features ?: throw EngineException("内容特征提取器未接入 (需要 HuBERT/ContentVec 内容模型)")
        if (inputRate < 8000 || inputRate > 192000) throw EngineException("不支持的输入采样率: $inputRate")

        val timing = if (cfg.reportTiming && keepOpen == null) ConversionTiming() else null
        onStage("重采样 → 16 kHz")
        var x = Dsp.resample(input, inputRate, 16000)
        val rawWin = x // 特征缓存跨窗匹配基准 (live 窗=环形缓冲逐位拷贝)

        onStage("高通滤波 48 Hz")
        x = Dsp.highpass48(x)

        val pad = (16000 * cfg.padSec).toInt().coerceAtLeast(1)
        val padded = Dsp.reflectPad(x, pad, pad)

        onStage("基频提取 (100 Hz)")
        val pLenAll = padded.size / F0Extractor.FRAME
        if (pLenAll <= 0) throw EngineException("音频过短 (不足一帧 10ms)")
        // round443 回归修复 (0.0.201 惰性会话引入): 旧契约"坏 rmvpe 构造即抛→VM 回退内置 YIN"
        // 随惰性化移到了用时 — 此处兜住提取失败, 回退内置 YIN, 不让 f0 源坏模型炸掉整次转换
        val f0 = try {
            f0Provider?.extract(padded, cfg.f0UpKey)
        } catch (t: Throwable) {
            runCatching { android.util.Log.w("TyRVC/Engine", "rmvpe f0 提取失败, 回退内置 YIN: ${t.message}", t) }
            null
        } ?: F0Extractor.extract(padded, cfg.f0UpKey)

        // 实时逐跳特征复用 (round367, 300ms 主杠杆之二): keepTail 路径只对新增区跑
        // Hubert, 共享区帧跨窗复用 (产品形态 32000→~9000 采样); miss/错位→全量回退
        val featCache = if (keepTailFrames > 0 && cfg.liveFeatureCache) keepOpen?.feat else null
        var phone: Array<FloatArray>
        val cached = featCache?.let { cache ->
            tryFillLiveFeatures(cache, extractor, padded, rawWin, pad, pLenAll, keepOpen!!, cfg, keepTailFrames)
        }
        if (cached != null) {
            phone = cached
            onStage(
                "内容特征提取 (50 Hz) [缓存复用 ${featCache!!.reused}/${cached.size} 帧, 实喂 ${featCache.fedSamples} 采样]",
            )
        } else {
            phone = extractFeatures(extractor, padded, onStage)
            featCache?.store(rawWin, pad, padded.size, phone)
            if (featCache != null) onStage("内容特征提取 (50 Hz) [缓存未命中, 全量 ${padded.size} 采样]")
        }
        if (phone[0].size != FEATURE_DIM) {
            throw EngineException("特征维度 ${phone[0].size} != $FEATURE_DIM (仅支持 RVC v2)")
        }
        phone = Dsp.upsampleNearest2(phone) // 50Hz → 100Hz (帧复制, 与 pipeline F.interpolate nearest 一致)
        val pLen = minOf(pLenAll, phone.size)
        if (pLen <= 0) throw EngineException("特征长度为 0")
        if (phone.size > pLen) phone = phone.copyOfRange(0, pLen)
        val pitch = f0.coarse.copyOfRange(0, pLen)
        val nsff0 = f0.cont.copyOfRange(0, pLen)
        // round401 激励相位穿线: 帧相位前缀 Φ[f]=Σ_{i<f} f0[i]/100 (cycles);
        // 块输出区首帧初相 φ0=frac(phaseStart+Φ[s]) 注入 sin 模板 phase0 (Pad 帧首槽)
        val phasePrefix = DoubleArray(pLen + 1)
        for (i in 0 until pLen) phasePrefix[i + 1] = phasePrefix[i] + nsff0[i] / 100.0

            // round442: 提取/相位前缀全部就绪后, 合成前释放提取器会话 (见 Config 注释)
            if (keepOpen == null && cfg.releaseExtractorAfterFeatures) {
                runCatching { features?.close() }
                runCatching { f0Provider?.close() }
            }
            var os: OpenedSession? = keepOpen
        try {
            val env = OrtEnvironment.getEnvironment()
            timing?.endPreparation()
            if (os == null) os = openSession(cfg, onStage, env) // openSession内部自带onStage(加载模型)
            timing?.endOpen()
            val session = os.session // 智能转换: if判空后编译器已知非空 (!!是多余断言)
            // 静态长度检测: 部分导出(含本项目 rvc_whole)把帧维写死(如256) → 每块必须恰为 staticLen 帧
            // 且不能带上下文窗 (PC端E2E实测: 静态模型喂114帧直接 INVALID_ARGUMENT "Expected:256")。
            val staticLen = os.staticLen
            val chunkFrames = cfg.chunkT.coerceAtLeast(8)
            val ctxFrames = (cfg.padSec * 100f).toInt().coerceAtLeast(0)
            // (staticLen已在openSession内检测并随会话返回)
            // 流式模板契约 (pthkit, MicMask移植 round326): 输入恰{phone,pitch,pitchf}三件且静态帧 →
            //   输出=窗口末 STREAM_TEMPLATE_HOP 帧 (65帧过去上下文; LiveRvc原注释"输出与窗口末端对齐");
            //   标准静态导出 (rvc_whole): 输出=整窗 (hop=staticLen, context=0) — 两者统一为
            //   "窗口=[s-context, s-context+staticLen), 输出覆盖[s, s+hop), 直接拼接"。
            //   round353: 模板派生拆分 core ({phone,pitch,切割集} 无 lengths/sid) 同为 L35 流式契约
            //   (输出仍是模板的 35 帧 Slice) — isStreamContract 通用判定, 整图派生 core
            //   ({phone,phone_lengths,pitch,sid,切割集}) 仍整窗。
            val isStreamTemplate = staticLen > 0 && isStreamContract(session.inputNames.toSet())
            val hop = if (staticLen > 0) {
                if (isStreamTemplate) minOf(STREAM_TEMPLATE_HOP, staticLen) else staticLen
            } else 0
            val context = if (staticLen > 0) staticLen - hop else 0
            // round400 块缝交叉淡化 (修"转换割裂"; chunkBoundarySeamCheck 诊断 top20 跳变 8/20 落 0.35s 缝):
            // 流式契约相邻块输出重叠 seamOv 帧 (步距 hop→hop−seamOv), 拼接时重叠区线性淡入淡出 —
            // 消每块正弦激励 CumSum 相位/随机噪声重启造成的块边界波形跳变。L35: 步距 35→32,
            // keepTail=32 仍每跳恰 1 块 (keepTail≤step 契约保持)。
            val seamOv = if (isStreamTemplate) SEAM_OVERLAP_FRAMES else 0
            // L35 拆分模型的文件转换：只输出窗口内部，给生成器保留右侧上下文。
            // 实时常驻会话和其他模型仍走原网格。
            val fileWindow = keepOpen == null && !cfg.edgeTrim && isStreamTemplate &&
                staticLen == 100 && hop == STREAM_TEMPLATE_HOP &&
                os.sin?.session?.inputNames?.contains("phase0") == true
            val step = if (fileWindow) FILE_STREAM_STEP else
                blockStepFrames(staticLen, isStreamTemplate, hop, chunkFrames, cfg.edgeTrim)
            // round362 分块跳过 (300ms 主杠杆): 去pad裁掉段 / keepTail 不保留段 的块不执行
            // (round400: 跳过块后其重叠区退化为直接拼接 — 仅在裁剪/保留段边缘, 实时跳间另有 crossfade)。
            val plan = planChunks(pLen, step, cfg.padSec * 100f, keepTailFrames, forward = fileWindow)
            // 整数 dtype (round405): 按模型 pitch 声明直喂 (拆分模板 INT32 / 标准导出 INT64);
            // 运行期类型错 catch 回退仍保留作保险
            var useLong = !os.pitchInt32
            var perFrame = -1
            var modelRate = -1
            val pieces = ArrayList<Pair<Int, FloatArray>>(plan.size)
            var profileEnded = false
            for (fr in plan) {
                coroutineContext.ensureActive() // 协作式取消: 每块边界检查 (阻塞的编译/推理调用不可中断, 下一块生效)
                val s = fr.first
                val e = fr.last + 1
                val lead = if (fileWindow) minOf(FILE_STREAM_LEAD, s) else 0
                val synthesisStart = s - lead
                val cs: Int
                val fed: Int // 实际喂入模型的帧数
                if (staticLen > 0) {
                    cs = synthesisStart - context // cs<0 时 runChunk 首帧补齐
                    fed = staticLen  // 不足部分由 runChunk 用末帧/首帧补齐
                } else {
                    cs = maxOf(0, s - ctxFrames)
                    fed = minOf(pLen, e + ctxFrames) - cs
                }
                val realN = e - s
                val phase0 = fracCycles(phaseStart + phasePrefix[synthesisStart]).toFloat()
                onStage("合成 (${pieces.size + 1}/${plan.size})")
                val out = if (useLong) {
                    try {
                        runChunk(env, session, os.sin?.session, phone, pitch, nsff0, cfg.sid, cs, fed, int64 = true, phase0 = phase0, timing = timing)
                    } catch (t: Throwable) {
                        if (!looksLikeTypeMismatch(t.message ?: "")) {
                            throw EngineException("推理失败: ${t.message ?: t.javaClass.simpleName}")
                        }
                        useLong = false
                        runChunk(env, session, os.sin?.session, phone, pitch, nsff0, cfg.sid, cs, fed, int64 = false, phase0 = phase0, timing = timing)
                    }
                } else {
                    runChunk(env, session, os.sin?.session, phone, pitch, nsff0, cfg.sid, cs, fed, int64 = false, phase0 = phase0, timing = timing)
                }
                if (out.isEmpty()) throw EngineException("模型输出为空")
                if (perFrame < 0) {
                    // 静态: 每块输出覆盖 hop 帧 (标准=staticLen; 流式模板=35) → perFrame=out/hop
                    // 动态: 输出与喂入1:1 → perFrame=out/fed
                    val cover = if (staticLen > 0) hop else fed
                    if (out.size % cover != 0) {
                        throw EngineException("模型输出长度异常: ${out.size} 采样 / $cover 帧")
                    }
                    perFrame = out.size / cover
                    if (perFrame <= 0) throw EngineException("模型每帧输出为 0")
                    modelRate = perFrame * 100 // 帧率100Hz → 采样率
                }
                // 静态: 输出对齐窗口末 (标准 outStart=context=0; 流式模板 outStart=context=65) → 目标即输出起点
                // 动态: 输出覆盖整个喂入窗 → 按 (s-cs) 偏移取目标段
                var dstFrame = s
                val piece = if (staticLen > 0) {
                    // round400: 流式契约块输出=hop 帧 — seamOv>0 时取满 hop 与下块重叠 (pLen 封顶防越界)
                    // round432 edgeTrim: 剃块缘粗糙帧, 只留中段 (首块留头保覆盖无缺口)
                    val trimH = if (cfg.edgeTrim && isStreamTemplate && pieces.isNotEmpty()) EDGE_TRIM_H else 0
                    val trimT = if (cfg.edgeTrim && isStreamTemplate) EDGE_TRIM_T else 0
                    val pieceFrames = (if (fileWindow) minOf(realN + seamOv, pLen - s)
                        else if (seamOv > 0) minOf(hop, pLen - s) else realN) - trimH - trimT
                    dstFrame = s + trimH
                    if (pieceFrames <= 0) FloatArray(0)
                    else out.copyOfRange((lead + trimH) * perFrame, (lead + trimH + pieceFrames) * perFrame)
                } else {
                    val offset = (s - cs) * perFrame
                    out.copyOfRange(offset, offset + realN * perFrame)
                }
                pieces.add(dstFrame to piece)
                if (keepOpen == null && cfg.mainProfilePrefix != null && pieces.size == cfg.mainProfileBlockLimit) {
                    profileEnded = true
                    finishProviderProfile(session, onStage, discardTrace = true)
                }
            }

            timing?.endBlocks()
            onStage("后处理")
            val full = FloatArray(pLen * perFrame)
            // round400 块缝交叉淡化 + round411 微淡化: 相邻 piece 重叠 seamOv 帧, 但只在
            // 【前 fadeSamples (5ms)】线性淡入 (前块淡出/后块淡入同权重), 其余重叠区新块
            // 直接覆盖 — 30ms 全幅混合 = 3.1Hz 颤纹 (用户实测"声音扭曲"), 5ms 微淡化
            // 仍足以去点击 (相位穿线后缝位跳变已≈内容噪声水平); coveredUpTo 防跳块误混零。
            var coveredUpTo = 0
            val fadeSamples = seamFadeSamples(modelRate)
            for ((s, piece) in pieces) {
                val dst = s * perFrame
                // round413 缝位增益匹配: 块间幅度阶跃 = 颤纹主源 (平包络扫频实测 13% 阶跃,
                // 用户真音频 3.1Hz 包络调制 2× 背景) — 整块按重叠区 RMS 比缩放到前块电平
                // (clamp 0.6-1.7 防单块噪声放大), 阶跃消除后再微淡化。
                if (seamOv > 0 && coveredUpTo > dst && piece.isNotEmpty()) {
                    // RMS 估计窗 = fade 区 (实测两窗对比: 全重叠窗在 n=4 小样本下更差;
                    // q8/全精度 6× 阶跃差距两轮一致, 结论稳健)
                    val n = minOf(fadeSamples, coveredUpTo - dst, piece.size)
                    var es = 0.0
                    var ep = 0.0
                    for (i in 0 until n) {
                        es += full[dst + i].toDouble() * full[dst + i]
                        ep += piece[i].toDouble() * piece[i]
                    }
                    if (es > 1e-12 && ep > 1e-12) {
                        val g = (kotlin.math.sqrt(es) / kotlin.math.sqrt(ep)).coerceIn(0.5, 2.0).toFloat()
                        if (g != 1f) {
                            for (i in piece.indices) piece[i] = piece[i] * g
                        }
                    }
                }
                val blendEnd = if (seamOv > 0) {
                    minOf(dst + fadeSamples, coveredUpTo, dst + piece.size)
                } else {
                    dst
                }
                var i = 0
                while (dst + i < blendEnd) {
                    val a = (i + 1f) / (fadeSamples + 1f)
                    full[dst + i] = full[dst + i] * (1f - a) + piece[i] * a
                    i++
                }
                if (i < piece.size) piece.copyInto(full, dst + i, i, piece.size)
                coveredUpTo = maxOf(coveredUpTo, dst + piece.size)
            }
            // 去掉输入端反射 pad (对应 pipeline t_pad_tgt)
            val trim = (cfg.padSec * modelRate).toInt()
            val trimmed = full.size > 2 * trim
            val bodyStart = if (trimmed) trim else 0
            val bodyEnd = if (trimmed) full.size - trim else full.size
            // keepTailFrames>0 (实时): 只返回尾部保留段 — 跳过块的输出本就落在该段之外,
            // 故与全量输出的尾段一致 (round400 缝淡化后段首 seamOv 帧若参与块间混合可有
            // ≤3帧差异, 实时跳间另有 LiveConverter crossfade; 重采样时段边界 sinc 核
            // 支持区约±20采样可能有极小差异, crossfade 覆盖, 可忽略)
            val segStart = if (keepTailFrames > 0) {
                maxOf(bodyStart, bodyEnd - keepTailFrames * perFrame)
            } else {
                bodyStart
            }
            val body = full.copyOfRange(segStart, bodyEnd)
            val outRate = if (cfg.outputSampleRate in 16000..192000 && cfg.outputSampleRate != modelRate) {
                cfg.outputSampleRate
            } else {
                modelRate
            }
            val audio = if (outRate != modelRate) Dsp.resample(body, modelRate, outRate) else body
            // round424: 响度包络跟随输入 (参考 pipeline.py change_rms 逐式) — 输出动态=
            // 说话人自然起伏, 消块率波浪感。round449 (用户②"实时更明显"定量: 实时包络CV
            // 1.454 vs 离线 1.134 vs 源 1.281; 病根=此前仅批量生效, 实时只有逐跳标量
            // matchGain): 实时分支补【尾段对齐】逐窗包络跟随 — 输入取去 pad 后与输出尾段
            // 等长的末段; 邻窗两次渲染的增益差由 LiveConverter matchGain+crossfade 吸收。
            val audioFinal = if (cfg.rmsMixRate > 0f && cfg.rmsMixRate < 1f) {
                onStage("响度包络跟随 (change_rms)")
                if (keepTailFrames == 0) {
                    Dsp.changeRms(x, 16000, audio, outRate, cfg.rmsMixRate)
                } else {
                    val trimIn = if (trimmed) (cfg.padSec * 16000).toInt() else 0
                    val bodyIn = if (trimmed && x.size > 2 * trimIn) {
                        x.copyOfRange(trimIn, x.size - trimIn)
                    } else {
                        x
                    }
                    val inLen = ((audio.size.toLong() * 16000L) / outRate).toInt().coerceIn(1, bodyIn.size)
                    Dsp.changeRms(
                        bodyIn.copyOfRange(bodyIn.size - inLen, bodyIn.size),
                        16000, audio, outRate, cfg.rmsMixRate,
                    )
                }
            } else {
                audio
            }
            // round401 相位接力: 实时 keepTail 路径窗口每跳前移 shift 帧 (=hopSec×100) →
            // 下一窗帧0的相位 = frac(phaseStart + Φ[shift]) (批量 keepTail=0 取 pLen, 无下游)
            // round417: 接力推进按【窗口内容前移帧数】(phaseShiftFrames), 与保留帧数解耦 —
            // 重叠请求拼接使 keepTail > shift (33 vs 32), 沿用 keepTail 会每跳相位误差1帧
            // (frac(f0·10ms)) → 跳界相位跳变/响度台阶 (PC 实时模拟实测 18×)。
            val phaseEndFrames = when {
                phaseShiftFrames > 0 -> minOf(phaseShiftFrames, pLen)
                keepTailFrames > 0 -> minOf(keepTailFrames, pLen)
                else -> pLen
            }
            timing?.let { onStage(it.summary(pieces.size)) }
            if (cfg.mainProfilePrefix != null && keepOpen == null && !profileEnded) {
                finishProviderProfile(session, onStage, discardTrace = cfg.mainProfileBlockLimit != null)
            }
            return ConversionResult(audioFinal, outRate, fracCycles(phaseStart + phasePrefix[phaseEndFrames]))
        } catch (e: EngineException) {
            throw e
        } catch (e: CancellationException) {
            throw e // 协程取消原样上抛 (finally 仍会关闭 session)
        } catch (e: Throwable) {
            // logcat留痕 (round211): 引擎内部错误是设备排障最有价值的栈, UI只留一行摘要
            // (runCatching 守卫: JVM 单测无 Android 框架, Log 未 mock)
            runCatching { android.util.Log.e("TyRVC/Engine", "convert failed", e) }
            throw EngineException("推理失败: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            if (keepOpen == null) os?.close() // 实时会话由LiveConverter持有, 此处不关
        }
    }

    /**
     * 打开的引擎会话 (待办7第②步抽出): 批量convert与实时LiveConverter共用 —
     * 批量路径open→run→close行为不变(E2E×8守护); 实时路径open一次、多窗口复用、stop时close。
     * staticLen在打开时检测一次 (静态模型每块恰帧数, 与会话语义绑定)。
     */
    // internal(非private): LiveSession.internal属性需同级可见性 — Kotlin可见性规则(round298)
    internal class OpenedSession(
        val session: OrtSession,
        val opts: OrtSession.SessionOptions,
        val staticLen: Int,
        /** 双模块拆分: 配对正弦模块会话 (round349); null=单模型 */
        val sin: OpenedSession? = null,
        /** 实时逐跳特征复用缓存 (round367): 仅 keepTail 路径启用 */
        val feat: FeatureCache = FeatureCache(),
    ) {
        /**
         * round405: pitch 输入 dtype 一次性判定 (按模型声明) — 拆分模板 round403 起声明 INT32
         * (QNN 不收 INT64 输入), 标准导出仍 INT64。此前每推理首块都要撞一次类型错再回退,
         * 现按声明直喂, 运行期 catch 回退仍保留作保险。
         */
        val pitchInt32: Boolean by lazy {
            runCatching {
                (session.inputInfo["pitch"]?.info as? ai.onnxruntime.TensorInfo)?.type ==
                    ai.onnxruntime.OnnxJavaType.INT32
            }.getOrDefault(false)
        }

        fun close() {
            try { sin?.close() } catch (_: Throwable) {}
            try { session.close() } catch (_: Throwable) {}
            try { opts.close() } catch (_: Throwable) {}
        }
    }

    /** 创建引擎会话 (原convertInternal内联块的等价外提): ctx缓存加载/编译 + 静态帧检测 */
    private fun openSession(cfg: Config, onStage: (String) -> Unit, env: OrtEnvironment): OpenedSession {
        val main = openOne(cfg.modelPath, cfg, onStage, env)
        val sin = cfg.sinModelPath?.let { sp ->
            onStage("加载正弦模块 (双模块拆分)")
            // round374 定案 (0.0.136 探针判读): 正弦激励模块【恒 CPU】, core 仍走 cfg
            // 后端 (HTP)。l_sin_gen 算子集 (Mod/CumSum/ScatterND/Resize/Random) 在
            // QNN HTP 上数值崩坏, 且是"整图崩坏/引擎链崩坏"的统一根因:
            //   直跑 sin-CPU + core-HTP      cos=0.99992 ✓ (RVC-HTP-BST/CTX 全部如此)
            //   引擎 sin-HTP + core-HTP      cos=-0.0384 ❌ (ENGINE-SPLIT)
            //   整图内置 l_sin_gen on HTP    cos=0.017 ❌ (WHOLE-F160≈F161, fp16 无关)
            // sin 仅 490KB 纯数学, CPU warm 15ms — 代价可忽略。契约测试锁死防回归。
            openOne(sp, sinOpenConfig(cfg), onStage, env)
        }
        return if (sin == null) main else OpenedSession(main.session, main.opts, main.staticLen, sin)
    }

    /** 正弦激励模块的会话配置 (round374 定案): 恒 CPU — 见 openSession 证据链, 测试锁死 */
    internal fun sinOpenConfig(cfg: Config): Config = cfg.copy(backend = "cpu", mainProfilePrefix = null)

    /**
     * 会话打开 (带 HTP→CPU 兜底): QNN 注册/编译失败 (如 QDQ 产物不被 QNN 接受等)
     * 不再让整个链路"不能使用 NPU" — 明示 stage 回退原因后用 CPU 跑通;
     * 下游按需再查真因 (stage 首行即证据)。round388 用户: 双机 HTP 起不来。
     */
    private fun openOne(modelPath: String, cfg: Config, onStage: (String) -> Unit, env: OrtEnvironment): OpenedSession {
        try {
            return openBackend(modelPath, cfg, onStage, env)
        } catch (e0: Throwable) {
            if (cfg.backend != "htp") throw e0
            var e = e0
            // round438 (目标③ NPU 回退之谜·产品侧缓解): 头号嫌疑=HTP 编译内存压力 —
            // burst 模式 (htp_performance_mode=burst) 额外吃内存。先清 NPU 编译缓存 +
            // burst off 重试一次: 成功=当场保住 NPU 且"内存压力"嫌疑坐实; 失败=确定性
            // 真因 (重试错误为准, 更接近稳态), 由下方 WARN 行带走 (0.0.197: 带模型名+JVM内存)
            if (Qnn.effectiveBurst(cfg.burst)) {
                onStage("HTP 打开失败 → 清 NPU 编译缓存 + burst off 重试 (内存压力嫌疑)…")
                runCatching { contextCacheFile(modelPath, cfg.fp16).delete() }
                try {
                    val s = openBackend(modelPath, cfg.copy(burst = false), onStage, env)
                    // round461: 会话级闸门 — 后续模型不再白付 burst-on 失败编译
                    Qnn.burstForcedOff = true
                    runCatching {
                        android.util.Log.w("TyRVC/Engine", "HTP retry(burst=off) OK → burst 内存压力嫌疑坐实: $modelPath")
                    }
                    onStage("HTP 重试成功 (burst off) — burst 内存压力嫌疑坐实, 本会话保持 NPU (后续模型直接 burst off)")
                    return s
                } catch (e2: Throwable) {
                    e = e2
                    runCatching { android.util.Log.e("TyRVC/Engine", "HTP retry(burst=off) failed → fallback CPU", e2) }
                }
            }
            // round402: QNN 注册/编译失败真因【全量落 logcat】(设备侧 `logcat TyRVC/Engine` 即证据);
            // stage 首行保留 140 字 (探针 txt 可读), 另补详情行 — 此前真因从未被捕获
            // (runCatching 守卫: JVM 单测无 Android 框架, Log 未 mock)
            runCatching { android.util.Log.e("TyRVC/Engine", "HTP open failed → fallback CPU", e) }
            val lines = (e.message ?: e.javaClass.simpleName).lineSequence()
                .map { it.trim() }.filter { it.isNotEmpty() }.take(3).toList()
            // round437 (目标③ NPU 回退之谜): WARN 行自带【失败模型名 + JVM 内存快照】—
            // 用户一条截图即可定性"哪个模型开不起 + 是否内存压力" (头号嫌疑=多模型常驻)
            val model = File(modelPath).name
            val mem = runCatching {
                val rt = Runtime.getRuntime()
                "JVM ${mb(rt.totalMemory() - rt.freeMemory())}/${mb(rt.totalMemory())}MB"
            }.getOrDefault("JVM mem ?")
            onStage("WARN: HTP 不可用 (${lines.first().take(140)}) → 已回退 CPU [$model $mem]")
            if (lines.size > 1) {
                onStage("HTP 详情: " + lines.drop(1).joinToString(" | ").take(300))
            }
            return openBackend(modelPath, cfg.copy(backend = "cpu"), onStage, env)
        }
    }

    private fun mb(bytes: Long): Long = bytes / (1024L * 1024L)

    private fun openBackend(modelPath: String, cfg: Config, onStage: (String) -> Unit, env: OrtEnvironment): OpenedSession {
        onStage("加载模型 (${cfg.backend})")
        val opts = OrtSession.SessionOptions()
        cfg.mainProfilePrefix?.let {
            opts.enableProfiling(it)
            if (cfg.mainProfileBlockLimit == null) {
                opts.setSessionLogLevel(ai.onnxruntime.OrtLoggingLevel.ORT_LOGGING_LEVEL_INFO)
            }
        }
        if (cfg.backend == "htp") {
            val devs = Qnn.devices(env)
            if (devs.isEmpty()) {
                throw EngineException("QNN EP 注册失败 (libonnxruntime_providers_qnn 未就绪)")
            }
            opts.addExecutionProvider(devs, Qnn.epOptions("htp", cfg.fp16, Qnn.effectiveBurst(cfg.burst)))
        } else {
            // round355: CPU 回退路径多线程 (300ms 优化一环; ORT 默认单线程 → ARM 8核闲置)
            // round520: 线程数可配 (cfg.cpuThreads, 0=自动)
            opts.setIntraOpNumThreads(
                if (cfg.cpuThreads > 0) cfg.cpuThreads
                else Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
            )
            opts.setInterOpNumThreads(1)
        }

        // NPU context 缓存 (与探针 CTX-GEN/LOAD 同机制): 首次编译落盘, 之后秒级加载。
        // 加载失败自动删缓存重新编译 → 最差也不劣于无缓存。
        val ctxFile = if (cfg.backend == "htp") contextCacheFile(modelPath, cfg.fp16) else null
        var session: OrtSession? = null
        if (ctxFile != null && ctxFile.exists()) {
            onStage("加载 NPU 编译缓存…")
            try {
                session = env.createSession(ctxFile.absolutePath, opts)
                if (cfg.reportTiming) onStage("[RVC-CACHE] hit")
            } catch (_: Throwable) {
                if (cfg.reportTiming) onStage("[RVC-CACHE] load_failed")
                ctxFile.delete()
                session = null
            }
        }
        if (session == null) {
            if (ctxFile != null) {
                opts.addConfigEntry("ep.context_enable", "1")
                opts.addConfigEntry("ep.context_file_path", ctxFile.absolutePath)
                opts.addConfigEntry("ep.context_embed_mode", "1")
                onStage("编译 NPU 模型 (首次约60秒)…")
            }
            session = env.createSession(modelPath, opts)
            if (ctxFile != null && cfg.reportTiming) onStage("[RVC-CACHE] generated=${ctxFile.isFile}")
        }
        val s = session ?: throw EngineException("会话创建失败 (session=null)")
        if (cfg.backend == "htp") {
            // round469 (③取证闭环 #2, 用户: "NPU提示不变"): HTP 会话成功打开的显式证据行 —
            // 完成消息"HTP 生效"标记的来源 (回退由 openOne 的 WARN 行带走; 两者必居其一)
            onStage("NPU: HTP 会话就绪 (${File(modelPath).name})")
        }
        // round375 护栏: BYO 整图模型 (5输入含 nsff0 = 内置 l_sin_gen) 在 HTP 已知
        // 数值崩坏 (0.0.136 探针 cos=0.017) → 显式 stage 警示, 防用户拿到噪还无提示。
        // 产品路径恒为拆分对 (sin 恒 CPU) 不受影响; 整图用户应拆分对或切 CPU 后端。
        if (cfg.backend == "htp" && isWholeContract(s.inputNames.toSet())) {
            onStage("WARN: 整图模型在 HTP 已知数值崩坏 (内置 l_sin_gen) — 请用拆分对(自动配对 .sin.onnx)或 CPU 后端")
        }
        return OpenedSession(s, opts, detectStaticFrames(s))
    }

    /**
     * 整图契约判定 (round375 护栏, 纯函数锁测): phone+nsff0 且 ≥5 输入 =
     * 内置 l_sin_gen 的整图导出 — 在 HTP 上数值已知崩坏 (拆分对/正弦模块均不满足此形)。
     */
    internal fun isWholeContract(names: Set<String>): Boolean =
        "phone" in names && "nsff0" in names && names.size >= 5

    /** 实时会话句柄 (对外不透明; 内部持有常驻OpenedSession — 待办7第③步) */
    class LiveSession internal constructor(internal val os: OpenedSession)

    /**
     * 实时: 打开常驻会话 (一次持有, 多窗口复用 —批量路径仍是每次开合)。
     * 首次HTP =60s编译或ctx缓存秒级加载, 进度经onStage回给UI。
     */
    fun openLive(cfg: Config, onStage: (String) -> Unit = {}): LiveSession {
        val env = OrtEnvironment.getEnvironment()
        return LiveSession(openSession(cfg, onStage, env))
    }

    /**
     * 实时: 对16k单声道窗口跑完整管线 (复用常驻会话, 不关闭)。
     * 窗口建议0.5-2s: 内含f0/contentvec/分块合成本身支持小窗口; 输出=窗口时长的完整变声结果,
     * 调用方(LiveConverter)自行取新增段+crossfade回放。
     * keepTailFrames (round362): >0 时只返回输出尾部该帧数 — 调用方本就只消费尾段,
     * 引擎据此跳过不相干块 (L35 实时 8块→2块, 结果尾段逐位一致)。
     */
    suspend fun convertWindow(
        window16k: FloatArray,
        cfg: Config,
        live: LiveSession,
        keepTailFrames: Int = 0,
        onStage: (String) -> Unit = {},
        phaseStart: Double = 0.0,
        phaseShiftFrames: Int = 0,
    ): ConversionResult =
        convertInternal(
            window16k, 16000, cfg, onStage,
            keepOpen = live.os, keepTailFrames = keepTailFrames, phaseStart = phaseStart,
            phaseShiftFrames = phaseShiftFrames,
        )

    /** 实时: 关闭常驻会话 (stop时调用) */
    fun closeLive(live: LiveSession) {
        live.os.close()
    }

    /**
     * NPU context 缓存文件: <model>.ctx.<versionCode>.<fp16档>.<大小_时间戳>
     * - versionCode 入键: 升级自动失效
     * - fp16 参与编译 → 入键 ("d"=默认不传键 / "1" / "0")
     * - 模型身份(大小+mtime): 同名文件被替换后自动失效
     * - 旧键文件顺带清理, 防止 models 目录堆积
     */
    private fun contextCacheFile(modelPath: String, fp16: String): File {
        val model = File(modelPath)
        val dir = model.parentFile ?: File(".")
        val fp16Tag = if (fp16.isEmpty()) "d" else fp16
        val identity = "${model.length()}_${model.lastModified()}"
        val name = "${model.name}.ctx.${com.example.kernelsustyleuikit.BuildConfig.VERSION_CODE}.$fp16Tag.$identity"
        val prefix = "${model.name}.ctx."
        dir.listFiles()?.forEach { f ->
            if (f.name.startsWith(prefix) && f.name != name) f.delete()
        }
        return File(dir, name)
    }

    /**
     * 实时特征复用 (round367): 以缓存填本窗 50Hz 帧, 只对合成块输入窗的新增区跑提取。
     * 需要区 = 块输入 [cs, fedEnd) (100Hz) 映射到 50Hz [cs/2, (fedEnd+1)/2) —
     * 其余帧在 pad 区, 合成不消费 (FeatureCache 内以外侧帧复制填充)。
     * 返回 null = 回退全量提取 (缓存 miss / 窗错位非320对齐 / 前提变化)。
     */
    private fun tryFillLiveFeatures(
        cache: FeatureCache,
        extractor: FeatureExtractor,
        padded: FloatArray,
        rawWin: FloatArray,
        pad: Int,
        pLenAll: Int,
        os: OpenedSession,
        cfg: Config,
        keepTailFrames: Int,
    ): Array<FloatArray>? {
        val mPrev = cache.size()
        if (mPrev <= 0) return null
        val pLenGuess = minOf(pLenAll, 2 * mPrev) // 与 fill 后的实际 pLen 恒一致
        if (pLenGuess <= 0) return null
        val staticLen = os.staticLen
        val isStream = staticLen > 0 && isStreamContract(os.session.inputNames.toSet())
        val hop = if (staticLen > 0) {
            if (isStream) minOf(STREAM_TEMPLATE_HOP, staticLen) else staticLen
        } else 0
        val context = if (staticLen > 0) staticLen - hop else 0
        val ctxFrames = (cfg.padSec * 100f).toInt().coerceAtLeast(0)
        val step = blockStepFrames(staticLen, isStream, hop, cfg.chunkT.coerceAtLeast(8), cfg.edgeTrim) // round400/432: 与 convertInternal 同口径 (缝淡化步距)
        val plan = planChunks(pLenGuess, step, cfg.padSec * 100f, keepTailFrames)
        if (plan.isEmpty()) return null
        val s0 = plan.first().first
        val eN = plan.last().last + 1
        val cs = if (staticLen > 0) s0 - context else maxOf(0, s0 - ctxFrames)
        val fedEnd = if (staticLen > 0) cs + staticLen else minOf(pLenGuess, eN + ctxFrames)
        val needLo = (cs / 2).coerceAtLeast(0)
        val needHi = ((fedEnd + 1) / 2).coerceAtMost(mPrev)
        return cache.fill(extractor, padded, rawWin, pad, needLo, needHi)
    }

    // ---- 内容特征提取 (长音频分段; 参数见文件顶部常量) ----
    // Hubert 自注意力 T²: 整段5min≈14GB 临时张量 → 超阈值分段, 段间重叠+裁边消边缘效应。
    private suspend fun extractFeatures(
        extractor: FeatureExtractor,
        padded: FloatArray,
        onStage: (String) -> Unit,
    ): Array<FloatArray> {
        if (padded.size <= WHOLE_EXTRACT_MAX_SAMPLES) return extractor.extract(padded)
        // hubert 自然帧数契约 (N-400)/320+1 — 与整段路径同口径
        val targetFrames = (padded.size - 400) / FEATURE_STRIDE + 1
        val out = ArrayList<FloatArray>(targetFrames + 8)
        var k = 0
        while (k * SEGMENT_SAMPLES < padded.size) {
            // 协作式取消: 每段边界检查 — 长音频特征提取可达数十秒, 不检查则取消要等全部段跑完
            coroutineContext.ensureActive()
            onStage("内容特征分段 ${k + 1}…")
            val keepFrom = k * SEGMENT_SAMPLES / FEATURE_STRIDE
            val keepTo = minOf((k + 1) * SEGMENT_SAMPLES / FEATURE_STRIDE, targetFrames)
            val s0 = maxOf(0, k * SEGMENT_SAMPLES - SEGMENT_OVERLAP_SAMPLES)
            val e0 = minOf(padded.size, (k + 1) * SEGMENT_SAMPLES + SEGMENT_OVERLAP_SAMPLES)
            val seg = extractor.extract(padded.copyOfRange(s0, e0))
            if (seg.isEmpty()) throw EngineException("内容特征提取无输出 (段 ${k + 1})")
            val base = s0 / FEATURE_STRIDE // 段本地帧 j ↔ 全帧 base+j (s0 对齐320网格)
            val from = maxOf(0, keepFrom - base)
            val to = minOf(seg.size, keepTo - base)
            for (j in from until to) out.add(seg[j])
            k++
        }
        if (out.isEmpty()) throw EngineException("内容特征提取无输出")
        // 对齐帧数契约: 超出裁末尾, 不足补末帧 (真实提取器与公式可能差±1-2帧)
        while (out.size > targetFrames) out.removeAt(out.size - 1)
        while (out.size < targetFrames) out.add(out[out.size - 1])
        return out.toTypedArray()
    }

    private fun finishProviderProfile(session: OrtSession, onStage: (String) -> Unit, discardTrace: Boolean) {
        val summary = runCatching {
            val path = session.endProfiling()
            check(path.isNotBlank())
            val trace = File(path)
            try { summarizeProviderProfile(trace, includeTraceName = !discardTrace) }
            finally { if (discardTrace) trace.delete() }
        }.getOrElse { "[RVC-PROVIDERS] unavailable: ${it.javaClass.simpleName}" }
        onStage(summary)
    }

    private fun summarizeProviderProfile(file: File, includeTraceName: Boolean): String {
        val events = org.json.JSONArray(file.readText())
        val counts = sortedMapOf<String, Int>()
        val micros = sortedMapOf<String, Long>()
        val kernels = sortedMapOf<String, MutableSet<String>>()
        for (i in 0 until events.length()) {
            val event = events.optJSONObject(i) ?: continue
            val name = event.optString("name")
            if (event.optString("cat") != "Node" || !name.endsWith("_kernel_time")) continue
            val provider = event.optJSONObject("args")?.optString("provider").orEmpty()
            if (provider.isBlank()) continue
            counts[provider] = (counts[provider] ?: 0) + 1
            micros[provider] = (micros[provider] ?: 0L) + event.optLong("dur")
            kernels.getOrPut(provider) { mutableSetOf() }.add(name)
        }
        return counts.entries.joinToString(", ", prefix = "[RVC-PROVIDERS] ") { (ep, calls) ->
            "$ep kernels=${kernels.getValue(ep).size} calls=$calls trace_us=${micros.getValue(ep)}"
        }.let { if (counts.isEmpty()) "$it no_attributed_events" else it } +
            if (includeTraceName) " trace=${file.name}" else ""
    }

    private class ConversionTiming {
        private val start = System.nanoTime()
        private fun cpuMs(): Long? = runCatching { android.os.Process.getElapsedCpuTime() }.getOrNull()
        private val cpuStart = cpuMs()
        private var cpuPrepared: Long? = null
        private var cpuOpened: Long? = null
        private var cpuBlocksEnded: Long? = null
        private var prepared = start
        private var opened = start
        private var blocksEnded = start
        private var sine = 0L
        private var core = 0L
        fun endPreparation() { prepared = System.nanoTime(); cpuPrepared = cpuMs() }
        fun endOpen() { opened = System.nanoTime(); cpuOpened = cpuMs() }
        fun endBlocks() { blocksEnded = System.nanoTime(); cpuBlocksEnded = cpuMs() }
        inline fun <T> measure(isSine: Boolean, block: () -> T): T {
            val t = System.nanoTime()
            try { return block() } finally {
                val elapsed = System.nanoTime() - t
                if (isSine) sine += elapsed else core += elapsed
            }
        }
        fun summary(blocks: Int): String {
            fun ms(ns: Long) = ns / 1_000_000
            fun cpuDelta(a: Long?, b: Long?) = if (a == null || b == null) "na" else (b - a).toString()
            return "[RVC-TIMING] blocks=$blocks prep_ms=${ms(prepared-start)} open_ms=${ms(opened-prepared)} " +
                "sin_ms=${ms(sine)} core_ms=${ms(core)} block_other_ms=${ms(blocksEnded-opened-sine-core)} " +
                "post_ms=${ms(System.nanoTime()-blocksEnded)} " +
                "prep_cpu_ms=${cpuDelta(cpuStart, cpuPrepared)} open_cpu_ms=${cpuDelta(cpuPrepared, cpuOpened)} " +
                "blocks_cpu_ms=${cpuDelta(cpuOpened, cpuBlocksEnded)} post_cpu_ms=${cpuDelta(cpuBlocksEnded, cpuMs())}"
        }
    }

    private fun runChunk(
        env: OrtEnvironment,
        session: OrtSession,
        sinSession: OrtSession?,
        phone: Array<FloatArray>,
        pitch: IntArray,
        nsff0: FloatArray,
        sid: Int,
        cs: Int,
        n: Int,
        int64: Boolean,
        phase0: Float = 0f,
        timing: ConversionTiming? = null,
    ): FloatArray {
        val dims = phone[0].size
        // 统一索引钳制 (round326): idx=(cs+t)∈[0,pLen-1] —
        //   静态标准: 等价旧 min(t,realN-1) (末块超界→末帧补齐);
        //   流式模板: cs可为负 (首块头部 edge-pad 首帧) → L35铺窗的前提;
        //   动态: 旧公式在 t≥realN 时把未来上下文喂成重复帧 (bug), 现喂真实帧。
        val lastIdx = phone.lastIndex
        val phoneData = FloatArray(n * dims)
        for (t in 0 until n) {
            phone[(cs + t).coerceIn(0, lastIdx)].copyInto(phoneData, t * dims)
        }
        // 按会话声明动态喂入: 标准五输入 (含 phone_lengths/sid) 与 pthkit流式模板三输入
        //   ({phone,pitch,pitchf}, f0 名=pitchf) 共用本函数; 未声明的输入不喂 (ORT 多喂即报错)
        val names = session.inputNames.toSet()
        val feeds = LinkedHashMap<String, OnnxTensor>()
        try {
            feeds["phone"] = floatTensor(env, phoneData, longArrayOf(1, n.toLong(), dims.toLong()))
            if ("phone_lengths" in names) feeds["phone_lengths"] = intTensor(env, intArrayOf(n), longArrayOf(1), int64)
            feeds["pitch"] = intTensor(
                env,
                IntArray(n) { pitch[(cs + it).coerceIn(0, pitch.lastIndex)] },
                longArrayOf(1, n.toLong()),
                int64,
            )
            if ("sid" in names) feeds["sid"] = intTensor(env, intArrayOf(sid), longArrayOf(1), int64)
            if (sinSession != null) {
                // 双模块拆分链式 (round349/352): sin(nsff0 窗) → 切割集张量 → core;
                // 切割集可为【多张量】(模板派生对=5切边; 探针对=1) — 按【名】把 sin 输出
                // 喂给 core 同名输入 (sin 输出名=切割张量名); core 不声明 f0 则跳过
                val extras = names - setOf("phone", "phone_lengths", "pitch", "sid", "nsff0", "pitchf")
                if (extras.isEmpty()) throw EngineException("拆分主模型未声明切割集输入")
                val sinIn = sinSession.inputNames.first { it != "phase0" }
                val sinFeeds = LinkedHashMap<String, OnnxTensor>()
                var sinRes: OrtSession.Result? = null
                try {
                    sinFeeds[sinIn] = floatTensor(
                        env,
                        FloatArray(n) { nsff0[(cs + it).coerceIn(0, nsff0.lastIndex)] },
                        longArrayOf(1, n.toLong()),
                    )
                    // round401 相位穿线: 新 sin 模板带 phase0 输入 (Pad 帧首槽) → 注入输出区
                    // 首帧全局累积相位 (cycles); 旧模板无此输入 → 不喂, 行为不变
                    if ("phase0" in sinSession.inputNames.toSet()) {
                        sinFeeds["phase0"] = floatTensor(env, floatArrayOf(phase0), longArrayOf(1))
                    }
                    sinRes = timing?.measure(true) { sinSession.run(sinFeeds) } ?: sinSession.run(sinFeeds)
                    if (sinRes.size() == 0) throw EngineException("正弦模块没有输出")
                    val outNames = sinSession.outputNames.toList()
                    for (e in extras) {
                        val oi = outNames.indexOf(e)
                        if (oi < 0) throw EngineException("正弦模块缺少切割张量输出: $e (有 ${outNames.joinToString()})")
                        feeds[e] = sinRes[oi] as OnnxTensor
                    }
                    (timing?.measure(false) { session.run(feeds) } ?: session.run(feeds)).use { res ->
                        if (res.size() == 0) throw EngineException("模型没有输出")
                        return flatten(res[0].value)
                    }
                } finally {
                    for (e in extras) feeds.remove(e) // 切割张量归 sinRes 所有
                    try { sinRes?.close() } catch (_: Throwable) {}
                    sinFeeds.values.forEach { it.close() }
                }
            } else {
                val f0Name = if ("nsff0" in names) "nsff0" else "pitchf"
                feeds[f0Name] = floatTensor(
                    env,
                    FloatArray(n) { nsff0[(cs + it).coerceIn(0, nsff0.lastIndex)] },
                    longArrayOf(1, n.toLong()),
                )
                (timing?.measure(false) { session.run(feeds) } ?: session.run(feeds)).use { res ->
                    if (res.size() == 0) throw EngineException("模型没有输出")
                    return flatten(res[0].value)
                }
            }
        } finally {
            feeds.values.forEach { it.close() }
        }
    }

    /**
     * 静态帧数检测: 读 f0 输入声明形状 (标准导出=nsff0; pthkit流式模板=pitchf), 第1维 >0 →
     * 静态长度模型 (如 rvc_whole=256 / 流式模板=100); 动态(符号维/-1)或读取失败 →0 (走 chunkT+上下文窗动态路径)。
     */
    /**
     * 流式契约判定 (round353, 纯函数便于单测): 满足其一 → 输出=窗口末 STREAM_TEMPLATE_HOP 帧:
     *  · pthkit 流式模板: {phone, pitch, pitchf}
     *  · 模板派生拆分 core: {phone, pitch} + 切割集 (1..N 非标准名, 无 lengths/sid)
     * 整图派生拆分 core ({phone,phone_lengths,pitch,sid,切割集}) 与标准五输入 → 整窗契约。
     */
    internal fun isStreamContract(names: Set<String>): Boolean {
        if (names == setOf("phone", "pitch", "pitchf")) return true
        val known = setOf("phone", "phone_lengths", "pitch", "sid", "nsff0", "pitchf")
        val extras = names - known
        return extras.isNotEmpty() &&
            names.containsAll(setOf("phone", "pitch")) &&
            "phone_lengths" !in names && "sid" !in names
    }

    private fun detectStaticFrames(session: OrtSession): Int = try {
        // getInputInfo() → Map<String, NodeInfo>; NodeInfo.getInfo() → ValueInfo (运行时为 TensorInfo)
        // f0 声明 (标准=nsff0 / 流式模板=pitchf); 拆分主模型 core 无 f0 输入 → 退 pitch (round349)
        val f0Name = when {
            session.inputInfo.containsKey("nsff0") -> "nsff0"
            session.inputInfo.containsKey("pitchf") -> "pitchf"
            else -> "pitch"
        }
        val shape = (session.inputInfo[f0Name]?.info as? ai.onnxruntime.TensorInfo)?.shape
        val d = shape?.getOrNull(1) ?: -1L
        if (d > 0) d.toInt() else 0
    } catch (_: Throwable) {
        0
    }

    private fun floatTensor(env: OrtEnvironment, data: FloatArray, shape: LongArray): OnnxTensor {
        val buf = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        buf.put(data)
        buf.rewind()
        return OnnxTensor.createTensor(env, buf, shape)
    }

    private fun intTensor(env: OrtEnvironment, data: IntArray, shape: LongArray, int64: Boolean): OnnxTensor {
        return if (int64) {
            val buf = ByteBuffer.allocateDirect(data.size * 8).order(ByteOrder.nativeOrder()).asLongBuffer()
            for (v in data) buf.put(v.toLong())
            buf.rewind()
            OnnxTensor.createTensor(env, buf, shape)
        } else {
            val buf = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asIntBuffer()
            buf.put(data)
            buf.rewind()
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

    private fun looksLikeTypeMismatch(msg: String): Boolean {
        val m = msg.lowercase()
        return m.contains("data type") || m.contains("datatype") ||
            m.contains("int32") || m.contains("int64") || m.contains("type mismatch")
    }
}

/** round401 相位穿线: cycles 取小数部分 ([0,1)) — sin(2πx) 周期性, 整数部分无意义 */
private fun fracCycles(x: Double): Double {
    var v = x % 1.0
    if (v < 0) v += 1.0
    return v
}

/**
 * 块步距 (帧) — round400 块缝交叉淡化统一口径 (convertInternal 与 tryFillLiveFeatures 共用):
 * 流式契约 = hop−SEAM_OVERLAP_FRAMES (相邻块输出重叠, 拼接时重叠区线性淡化);
 * round432 edgeTrim = 贡献长(hop−EDGE_TRIM_H−EDGE_TRIM_T)−EDGE_TRIM_FADE_OV (只拼干净中段);
 * 静态整窗 = hop; 动态 = chunkT。
 */
private fun blockStepFrames(
    staticLen: Int,
    isStream: Boolean,
    hop: Int,
    chunkFrames: Int,
    edgeTrim: Boolean = false,
): Int =
    if (staticLen > 0) {
        if (isStream) {
            if (edgeTrim) {
                (hop - EDGE_TRIM_H - EDGE_TRIM_T - EDGE_TRIM_FADE_OV).coerceAtLeast(1)
            } else {
                (hop - SEAM_OVERLAP_FRAMES).coerceAtLeast(1)
            }
        } else hop
    } else {
        chunkFrames
    }

/**
 * 分块执行计划 (纯函数, 单测覆盖 — round362/364/365): 返回【需要执行】的块输出帧区间列表。
 * 跳过规则 (被跳块的输出本就被丢弃, 结果逐位不变): 整块落在去pad裁剪区或
 * keepTailF 不保留段的块不执行。
 * round365 反向锚定网格: 块从 bodyEnd 向前铺 (…, [b−2s,b−s), [b−s,b)) →
 *  keepTail 的保留段 [bodyEnd−keepTailF, bodyEnd) 在 keepTailF≤step 时【恒为整块】
 *  → 产品 L35 实时每跳恰 1 块, 且与特征帧数契约差异解耦 (contentvec
 *  T=(N−400)/320+1 vs 假特征 N/320 → pLen 可差2帧; 正向网格会把保留段劈成2块)。
 *  帧与采样换算 (去pad边界可能切在帧中间) = floor(segStart/perFrame) /
 *  ceil(bodyEnd/perFrame), perFrame 约掉 → 只依赖 padSec·100 帧数。
 *  s0<0 (微型输入, 块比保留段还长) 回退正向网格。
 */
internal fun planChunks(pLen: Int, step: Int, padFrames: Float, keepTailF: Int, forward: Boolean = false): List<IntRange> {
    if (pLen <= 0 || step <= 0) return emptyList()
    val trimmed = pLen > 2f * padFrames // 去pad是否生效不确定时按不去pad (只多跑不漏)
    val bodyStartF = if (trimmed) padFrames else 0f
    val bodyEndF = if (trimmed) pLen - padFrames else pLen.toFloat()
    val segStartF = if (keepTailF > 0) maxOf(bodyStartF, bodyEndF - keepTailF) else bodyStartF
    val segStartI = kotlin.math.floor(segStartF.toDouble()).toInt()
    val bodyEndI = kotlin.math.ceil(bodyEndF.toDouble()).toInt().coerceAtMost(pLen)
    val count = (bodyEndI - segStartI + step - 1) / step // 覆盖 [segStartI, bodyEndI) 所需块数
    val s0 = bodyEndI - count * step
    val all = ArrayList<IntRange>()
    if (!forward && s0 >= 0) {
        var s = s0
        while (s < bodyEndI) {
            val e = minOf(s + step, bodyEndI)
            all.add(s until e)
            s = e
        }
        return all
    }
    // 回退正向网格 (s0<0: 块比保留段长的微型输入) — 仍按裁剪区/保留段跳块
    val skipLeft = segStartI
    val skipRight = bodyEndI
    var s = 0
    while (s < pLen) {
        val e = minOf(s + step, pLen)
        val r = s until e
        if (e > skipLeft && s < skipRight) all.add(r)
        s = e
    }
    return if (all.isEmpty()) listOf(0 until pLen) else all
}
