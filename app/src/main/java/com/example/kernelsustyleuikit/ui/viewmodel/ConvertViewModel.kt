package com.example.kernelsustyleuikit.ui.viewmodel

import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.kernelsustyleuikit.engine.AudioDecoder
import com.example.kernelsustyleuikit.engine.F0Provider
import com.example.kernelsustyleuikit.engine.HubertOnnxFeatureExtractor
import com.example.kernelsustyleuikit.engine.Pcm
import com.example.kernelsustyleuikit.engine.RmvpeF0Extractor
import com.example.kernelsustyleuikit.engine.RvcEngine
import com.example.kernelsustyleuikit.engine.WavIo
import com.example.kernelsustyleuikit.data.repository.ModelImportException
import com.example.kernelsustyleuikit.data.repository.ModelRepository
import com.example.kernelsustyleuikit.data.repository.SettingsRepository
import com.example.kernelsustyleuikit.data.repository.SettingsRepositoryImpl
import com.example.kernelsustyleuikit.templateApp
import com.example.kernelsustyleuikit.ui.screen.convert.ConvertUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * 变声转换: 选输入音频 → (解码) → RvcEngine(选中模型 + 内容模型 + 推理设置) → 结果 wav (播放/保存)。
 * 大对象 (输入 PCM) 持有在字段, 不进 StateFlow。
 */
class ConvertViewModel(
    private val models: ModelRepository = ModelRepository(),
    private val settings: SettingsRepository = SettingsRepositoryImpl(),
) : ViewModel() {

    private val _uiState = MutableStateFlow(ConvertUiState())
    val uiState: StateFlow<ConvertUiState> = _uiState.asStateFlow()

    private var inputPcm: Pcm? = null
    private var convertJob: Job? = null

    private val resultFile: File
        get() = File(templateApp.cacheDir, RESULT_NAME)

    init {
        refresh()
    }

    fun refresh() {
        val selected = models.list().find { it.id == models.selectedId }
        val contentPath = models.contentModelPath
        _uiState.update {
            it.copy(
                voiceModelName = selected?.displayName,
                contentReady = contentPath.isNotEmpty() && File(contentPath).exists(),
                settingsSummary = buildSettingsSummary(),
                resultPath = if (resultFile.exists()) resultFile.absolutePath else null,
                canPlay = resultFile.exists(),
            )
        }
    }

    private fun buildSettingsSummary(): String = buildString {
        append("T=").append(settings.inferChunkT)
        append(" · ").append(if (settings.inferBackend == "htp") "HTP (NPU)" else "CPU")
        if (settings.inferBackend == "htp" && settings.inferBurst) append(" · burst")
        val sr = settings.inferOutputSampleRate
        if (sr == 0) append(" · 输出原生") else append(" · 输出 ").append(sr).append(" Hz")
    }

    /** 选择输入音频: 拷入缓存 → 解码 (WAV 直读 / 其它 MediaCodec) */
    fun pickInput(uri: Uri) {
        if (_uiState.value.running) return
        viewModelScope.launch {
            _uiState.update { it.copy(running = true, stage = "读取输入文件…", message = null, messageIsError = false) }
            try {
                val name = queryDisplayName(uri) ?: "audio_input"
                val cache = File(templateApp.cacheDir, INPUT_NAME)
                val pcm: Pcm = withContext(Dispatchers.IO) {
                    val input = templateApp.contentResolver.openInputStream(uri)
                        ?: throw ModelImportException("无法打开所选文件")
                    input.use { ins -> FileOutputStream(cache).use { outs -> ins.copyTo(outs) } }
                    _uiState.update { it.copy(stage = "解码音频…") }
                    val decoded = AudioDecoder.decode(cache.absolutePath)
                    // 输入时长上限10分钟: 更长输入在峰值内存(输入+分段特征+模型+输出)下有 OOM
                    // 风险 → 明确拒绝优于转换中途闪退 (largeHeap 只是缓解, 不是无限)
                    val maxSec = 600
                    if (decoded.samples.size > decoded.sampleRate * maxSec) {
                        throw IllegalArgumentException(
                            "输入过长: %.0f 分钟 (上限 %d 分钟)".format(
                                Locale.US,
                                decoded.samples.size.toDouble() / decoded.sampleRate / 60.0,
                                maxSec / 60,
                            )
                        )
                    }
                    decoded
                }
                inputPcm = pcm
                val secs = pcm.samples.size.toFloat() / pcm.sampleRate
                _uiState.update {
                    it.copy(
                        running = false,
                        stage = "",
                        inputName = name,
                        inputInfo = "%s · %.1f s · %d Hz".format(Locale.US, name, secs, pcm.sampleRate),
                    )
                }
            } catch (e: Throwable) {
                inputPcm = null
                // logcat留痕 (round211): UI消息会被下一次操作覆盖, 设备排障需要持久记录
                Log.e(TAG, "读取输入失败", e)
                _uiState.update {
                    it.copy(running = false, stage = "", message = "读取输入失败: ${e.message ?: e.javaClass.simpleName}", messageIsError = true)
                }
            }
        }
    }

    /** 导入内容模型 (contentvec/HuBERT): 拷入 + 冒烟校验 */
    fun importContent(uri: Uri) {
        if (_uiState.value.running) return
        viewModelScope.launch {
            _uiState.update { it.copy(running = true, stage = "导入内容模型…", message = null, messageIsError = false) }
            try {
                val path = models.importContentModel(uri) { s ->
                    _uiState.update { it.copy(stage = s) }
                }
                refresh()
                _uiState.update {
                    it.copy(running = false, stage = "", message = "内容模型已就绪: ${File(path).name}", messageIsError = false)
                }
            } catch (e: Throwable) {
                Log.e(TAG, "内容模型导入失败", e)
                _uiState.update {
                    it.copy(running = false, stage = "", message = "内容模型导入失败: ${e.message ?: e.javaClass.simpleName}", messageIsError = true)
                }
            }
        }
    }

    /** 执行转换: 依赖 输入PCM + 选中变声模型 + 内容模型 */
    fun convert() {
        if (_uiState.value.running) return
        // 输入预检 (同步快速失败): 既没选过、缓存也没有 → 立即提示;
        // 有缓存但需重解码的情况放到协程内 (IO)
        if (inputPcm == null && !File(templateApp.cacheDir, INPUT_NAME).exists()) {
            _uiState.update { it.copy(message = "请先选择输入音频", messageIsError = true) }
            return
        }
        val model = models.list().find { it.id == models.selectedId }
        if (model == null) {
            _uiState.update { it.copy(message = "请先在模型管理导入并选中变声模型", messageIsError = true) }
            return
        }
        val contentPath = models.contentModelPath
        if (contentPath.isEmpty() || !File(contentPath).exists()) {
            _uiState.update { it.copy(message = "请先导入内容模型 (contentvec)", messageIsError = true) }
            return
        }

        convertJob = viewModelScope.launch {
            val conversionStartedNs = System.nanoTime()
            _uiState.update { it.copy(running = true, stage = "准备…", message = null, messageIsError = false) }
            // 输入大数组可能已在上次成功转换后释放 → 从 pickInput 缓存按需重解码 (IO线程)
            val pcm = inputPcm ?: withContext(Dispatchers.IO) { decodeCachedInput() }
            if (pcm == null) {
                _uiState.update { it.copy(running = false, stage = "", message = "请先选择输入音频", messageIsError = true) }
                return@launch
            }
            val extractor = HubertOnnxFeatureExtractor(contentPath, cpuThreads = settings.inferCpuThreads)
            // f0 提取器: 导入 rmvpe 时用之 (音调翻转攻坚), 否则 null → 引擎内建 YIN;
            // 与 extractor 同生命周期, finally 一起 close
            val f0 = createF0Provider()
            try {
                val engine = RvcEngine(extractor, f0)
                val baseCfg = RvcEngine.Config(
                    modelPath = model.filePath,
                    // 双模块拆分自动配对 (round350): 同目录 <stem>.sin.onnx 存在即走链式形态
                    sinModelPath = com.example.kernelsustyleuikit.engine.ModelValidator
                        .pairedSinIfExists(model.filePath),
                    chunkT = settings.inferChunkT,
                    cpuThreads = settings.inferCpuThreads,
                    backend = settings.inferBackend,
                    fp16 = settings.inferFp16,
                    burst = settings.inferBurst,
                    outputSampleRate = settings.inferOutputSampleRate,
                    f0UpKey = settings.inferF0UpKey,
                    rmsMixRate = settings.inferRmsMixRate,
                    padSec = settings.inferPadSec,
                    // round442 (目标③ 内存压力下药 #2): 提取完即释放 hubert/rmvpe 会话,
                    // HTP 编译落在峰值内存最低点 (详见 Config.releaseExtractorAfterFeatures)
                    // round520: 改由设置项控制 (默认开保持既有行为)
                    releaseExtractorAfterFeatures = settings.inferReleaseExtractor,
                    reportTiming = true,
                    mainProfilePrefix = if (settings.inferBackend == "htp")
                        File(templateApp.cacheDir, "file-providers").absolutePath else null,
                    mainProfileBlockLimit = 3,
                )
                var out: RvcEngine.ConversionResult
                // round469 (③取证闭环 #2, 用户: "NPU提示不变") — 完成消息【常显】NPU 证据行,
                // 四态必居其一 (生效/回退原因/无证据/未启用)。回退原因三源全覆盖:
                // ①openOne 的 "WARN: HTP 不可用" ②整图护栏 ③convert 异常降级重试
                var htpFallbackReason: String? = null
                var htpLiveEvidence: String? = null
                var wholeGuard = false
                // round473 (用户: "在 rvc 转换和输出时告诉用户目前是在 NPU 还是 CPU") —
                // stage 全程带实际后端前缀 (回退即翻 CPU), 输出消息同带简标
                var backendTag = if (baseCfg.backend == "htp") "待确认" else "CPU"
                val captureStage: (String) -> Unit = { s ->
                    when {
                        s.startsWith("WARN: HTP 不可用") -> {
                            htpFallbackReason = s.removePrefix("WARN: HTP 不可用 (").substringBefore(")").take(80)
                            backendTag = "CPU"
                        }
                        s.startsWith("[RVC-PROVIDERS]") && htpFallbackReason == null -> {
                            val (cpu, qnn) = providerCalls(s)
                            when {
                                qnn > 0 -> {
                                    backendTag = if (cpu > 0) "CPU+NPU" else "NPU"
                                    htpLiveEvidence = "采样：QNN $qnn 次，CPU $cpu 次"
                                }
                                cpu > 0 -> {
                                    backendTag = "CPU"
                                    htpFallbackReason = "采样仅见 CPU，未发现 QNN 执行"
                                }
                            }
                        }
                        s.startsWith("WARN: 整图模型") ->
                            wholeGuard = true
                    }
                    if (s.startsWith("[RVC-TIMING]") || s.startsWith("[RVC-CACHE]") || s.startsWith("[RVC-PROVIDERS]")) {
                        val line = "${System.currentTimeMillis()} requested=${baseCfg.backend} shown=$backendTag " +
                            "fp16=${baseCfg.fp16.ifEmpty { "default" }} burst_requested=${baseCfg.burst} " +
                            "split=${baseCfg.sinModelPath != null} model_bytes=${File(baseCfg.modelPath).length()} $s"
                        Log.i("TyRVC/Perf", line)
                        runCatching {
                            val report = File(templateApp.filesDir, "file_perf.txt")
                            if (report.length() >= 64 * 1024) report.writeText("")
                            report.appendText("$line\n")
                        }
                    } else {
                        _uiState.update { it.copy(stage = "[$backendTag] $s") }
                    }
                }
                try {
                    out = engine.convert(pcm.samples, pcm.sampleRate, baseCfg, onStage = captureStage)
                } catch (first: Throwable) {
                    // HTP 失败自动降级 CPU 重试一次 (保证"能用"; HTP 诊断归探针)
                    if (baseCfg.backend != "htp" || first is CancellationException) throw first
                    Log.w(TAG, "HTP失败,降级CPU重试: ${first.message}", first)
                    htpFallbackReason = "转换异常降级: ${(first.message ?: first.javaClass.simpleName).take(60)}"
                    backendTag = "CPU"
                    _uiState.update { it.copy(stage = "[CPU] HTP 失败,改用 CPU 重试…") }
                    out = engine.convert(pcm.samples, pcm.sampleRate, baseCfg.copy(backend = "cpu"), onStage = captureStage)
                }
                // 输入已用完 → 释放大数组, 峰值让位给写出缓冲 (长音频); 再次转换从缓存重解码
                inputPcm = null
                val outPcm = Pcm(out.audio, out.sampleRate)
                withContext(Dispatchers.IO) { WavIo.write(resultFile.absolutePath, outPcm) }
                val generationSeconds = (System.nanoTime() - conversionStartedNs) / 1e9
                _uiState.update {
                    it.copy(
                        running = false,
                        stage = "",
                        resultPath = resultFile.absolutePath,
                        canPlay = true,
                        message = "转换完成 · 生成用时 %.1f s · %d Hz · %s".format(
                            Locale.US, generationSeconds, out.sampleRate, backendTag,
                        ) + npuEvidenceSuffix(baseCfg.backend, htpFallbackReason, htpLiveEvidence, wholeGuard),
                        messageIsError = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e // 取消: 不写失败状态 (cancelConvert 已置"已取消")
            } catch (e: Throwable) {
                Log.e(TAG, "转换失败", e)
                _uiState.update {
                    it.copy(running = false, stage = "", message = "转换失败: ${e.message ?: e.javaClass.simpleName}", messageIsError = true)
                }
            } finally {
                extractor.close()
                f0?.close()
            }
        }
    }

    /**
     * f0 提取器接线 (round426): round526 起按 F0 来源分流 — builtin=内置 FCPE
     * (fp16, 无条件可用) / custom=自定义导入 (按 ONNX 签名识别 rmvpe/fcpe);
     * custom 无有效模型时回退内置; 构造失败回退 null (= 引擎内建 YIN)。
     */
    private fun createF0Provider(): F0Provider? {
        return try {
            val path = models.f0ModelPath
            val useCustom = models.inferF0Source == "custom" && path.isNotEmpty() && File(path).exists()
            if (!useCustom) {
                com.example.kernelsustyleuikit.engine.FcpeF0Extractor(
                    models.builtinFcpePath(),
                    cpuThreads = settings.inferCpuThreads,
                )
            } else {
                when (com.example.kernelsustyleuikit.engine.ModelValidator.detectF0Kind(path)) {
                    "fcpe" -> com.example.kernelsustyleuikit.engine.FcpeF0Extractor(path, cpuThreads = settings.inferCpuThreads)
                    else -> RmvpeF0Extractor(path, cpuThreads = settings.inferCpuThreads)
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "f0 模型加载失败, 回退内置 YIN: ${e.message}", e)
            null
        }
    }

    /** 输入大数组已释放时, 从 pickInput 留下的缓存文件按需重解码 (须在 IO 线程调用) */
    private fun decodeCachedInput(): Pcm? {
        val cache = File(templateApp.cacheDir, INPUT_NAME)
        if (!cache.exists()) return null
        // 缓存损坏时不能静默 — 外层会显示"请先选择输入音频"(误导:用户选过), logcat要留真因
        return runCatching { AudioDecoder.decode(cache.absolutePath) }
            .onFailure { Log.w(TAG, "缓存重解码失败(缓存可能损坏): ${cache.name}", it) }
            .getOrNull()
    }

    /** 取消当前转换 (协作式: 引擎在每块边界响应; 任务已完成时 no-op) */
    fun cancelConvert() {
        val job = convertJob ?: return
        if (!job.isActive) return
        job.cancel()
        _uiState.update { it.copy(running = false, stage = "", message = "已取消转换", messageIsError = false) }
    }

    /** 保存结果到用户选择的位置 (SAF) */
    fun saveTo(uri: Uri) {
        val path = _uiState.value.resultPath ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val out = templateApp.contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("无法打开目标文件")
                    out.use { o -> File(path).inputStream().use { it.copyTo(o) } }
                }
                _uiState.update { it.copy(message = "已保存到所选位置", messageIsError = false) }
            } catch (e: Throwable) {
                Log.e(TAG, "保存失败", e) // round213补: round211漏网点
                _uiState.update {
                    it.copy(message = "保存失败: ${e.message ?: e.javaClass.simpleName}", messageIsError = true)
                }
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? = try {
        templateApp.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0) c.getString(i) else null
            } else null
        }
    } catch (_: Throwable) {
        null
    }

    companion object {
        private const val INPUT_NAME = "convert_input_source.bin"
        private const val RESULT_NAME = "tyrv_converted.wav"
        private const val TAG = "TyRVC/Convert"

        internal fun providerCalls(summary: String): Pair<Int, Int> {
            fun calls(provider: String): Int = Regex("(?:^|[ ,])${provider} kernels=\\d+ calls=(\\d+)(?=\\s|$)")
                .find(summary)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            return calls("CPUExecutionProvider") to calls("QNNExecutionProvider")
        }

        /**
         * round469 (③取证闭环 #2): 完成消息尾部 NPU 证据行 — 四态必居其一,
         * 用户下一次截图即定案证据 (回退原因优先于生效标记)。
         */
        internal fun npuEvidenceSuffix(
            backend: String,
            fallbackReason: String?,
            liveEvidence: String?,
            wholeGuard: Boolean,
        ): String = when {
            backend != "htp" -> " · NPU: 未启用(设置为CPU)"
            fallbackReason != null -> " · NPU: HTP 回退 CPU($fallbackReason)"
            liveEvidence != null && wholeGuard ->
                " · NPU: HTP 生效($liveEvidence), 但整图模型已知数值崩坏(内置 l_sin_gen), 建议拆分对"
            liveEvidence != null -> " · NPU: HTP 生效($liveEvidence)"
            else -> " · NPU: 无HTP活动证据(疑静默CPU, 见logcat TyRVC/Engine)"
        }
    }
}
