package com.example.kernelsustyleuikit.ui.viewmodel

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.kernelsustyleuikit.engine.F0Provider
import com.example.kernelsustyleuikit.engine.LiveConverter
import com.example.kernelsustyleuikit.engine.RmvpeF0Extractor
import com.example.kernelsustyleuikit.engine.RvcEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.example.kernelsustyleuikit.data.repository.ModelRepository
import com.example.kernelsustyleuikit.data.repository.SettingsRepositoryImpl
import com.example.kernelsustyleuikit.templateApp
import java.io.File
import java.io.OutputStream

/**
 * 实时变声 (待办7第④步): 包装 LiveConverter 的启停与状态.
 * 权限: RECORD_AUDIO 由 UI 层请求(本VM只认"已授权才start"的契约)。
 * 配置: 模型/内容模型与文件转换共用 (ModelRepository同一选择), chunkT/后端等读推理设置。
 */
class LiveViewModel : ViewModel() {

    private val models = ModelRepository()

    data class LiveUiState(
        val running: Boolean = false,
        val stage: String = "",
        val message: String? = null,
        val messageIsError: Boolean = false,
        val lastConvertMs: Long = 0,
        /** 滑动窗均值/峰值ms (⑤延迟埋点: 真机<500ms判读) */
        val avgConvertMs: Long = 0,
        val maxConvertMs: Long = 0,
        /** 引擎/内容/变声三就绪 (启动前置检查的展示) */
        val ready: Boolean = false,
        /** 停止后暂存的输出录音路径 (null=无待导出录音 → "保存录音"入口隐藏) */
        val recordedPath: String? = null,
    )

    private val _uiState = MutableStateFlow(LiveUiState())
    val uiState: StateFlow<LiveUiState> = _uiState.asStateFlow()

    private var converter: LiveConverter? = null
    private var poller: Job? = null

    /**
     * rmvpe f0 会话 (round426): 进程内单实例复用 — LiveConverter 侧没有同步 close 时机,
     * 每次 start 都新建会重复泄漏 ORT 会话; 路径变化/VM 销毁时才换建/关闭。
     */
    private var f0Provider: F0Provider? = null
    private var f0ProviderPath: String? = null

    /** SAF输出流打开方式 — 测试注入点 (JVM不走contentResolver) */
    internal var openOutput: (Uri) -> OutputStream? = { templateApp.contentResolver.openOutputStream(it) }

    /** 回读就绪状态 (模型/内容模型选择变化时) */
    fun refresh() {
        val model = models.list().find { it.id == models.selectedId }
        val content = models.contentModelPath
        val ready = model != null && content.isNotEmpty() &&
            java.io.File(content).exists() && model.let { java.io.File(it.filePath).exists() }
        _uiState.update { it.copy(ready = ready) }
    }

    /** 启动实时变声 (前置: RECORD_AUDIO已授予 + 模型就绪) */
    fun startLive() {
        val s = _uiState.value
        if (s.running) return
        if (!s.ready) {
            refresh()
            if (!_uiState.value.ready) {
                _uiState.update { it.copy(message = "请先在模型管理与RVC页配好内容模型和变声模型", messageIsError = true) }
                return
            }
        }
        val model = models.list().find { it.id == models.selectedId } ?: return
        val settings = SettingsRepositoryImpl()
        val cfg = RvcEngine.Config(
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
            padSec = settings.inferPadSec,
        )
        val engine = RvcEngine(
            com.example.kernelsustyleuikit.engine.HubertOnnxFeatureExtractor(
                models.contentModelPath,
                cpuThreads = settings.inferCpuThreads,
            ),
            acquireF0(), // 已导入 rmvpe 用之, 否则 null → 引擎内建 YIN
        )
        // 录音暂存: app私有 live_rec/ (StreamWriter固定文件名, 新会话截断旧内容 → 状态先清防陈旧导出)
        _uiState.update { it.copy(recordedPath = null) }
        val recDir = File(templateApp.filesDir, "live_rec")
        // 新会话先清目录 (round309): 旧会话若仍在收尾, 其句柄写的是已unlink的旧inode,
        // 与新文件不同 inode 不会交织 — 这是固定文件名复用安全的前提
        recDir.deleteRecursively()
        val c = LiveConverter(
            engine,
            cfg,
            hopSec = LiveConverter.baseHopSec(settings.livePreferStability),
            recordDir = recDir,
            onRecorded = ::onRecordingFinished,
        )
        converter = c
        _uiState.update { it.copy(running = true, stage = "准备…", message = null, messageIsError = false) }
        c.start(
            onStage = { st -> _uiState.update { it.copy(stage = st) } },
            onDone = { msg ->
                _uiState.update { it.copy(running = false, stage = "", message = msg, messageIsError = true) }
            },
        )
        // 轮询: 每跳推理耗时(单值+滑窗均/峰) + 异常终态 (converter内部onDone只在异常时触发)
        poller?.cancel()
        poller = viewModelScope.launch {
            while (true) {
                delay(500)
                val ms = c.lastConvertMs
                val st = c.hopStats
                _uiState.update {
                    it.copy(lastConvertMs = ms, avgConvertMs = st.avgMs, maxConvertMs = st.maxMs)
                }
                if (!c.isRunning) {
                    // 正常stop或异常退出: 收敛状态 (onDone可能已写message)
                    _uiState.update { it.copy(running = false, stage = "") }
                    break
                }
            }
        }
    }

    /** UI统一开/关入口 (传给双UI的按钮) */
    fun onToggleForUi() {
        if (_uiState.value.running) stopLive() else startLive()
    }

    /** 权限被拒 (UI的RequestPermission回调) */
    fun micDenied() {
        _uiState.update { it.copy(message = "需要麦克风权限才能实时变声 (可在系统设置中开启)", messageIsError = true) }
    }

    /**
     * LiveConverter 录制收尾回调 (转换线程): 文件已封口 → 露出"保存录音"入口。
     * 空文件/未录制 (启动即失败) → 清状态不留死路径。
     */
    fun onRecordingFinished(path: String?) {
        // 新会话已启动 → 忽略上一会话的迟到回调 (round309: 固定文件名同路径, 迟到回调会把
        // 新会话的半截文件误当暂存露出)。本会话自身的回调不会撞此门: stop/异常路径都先置
        // running=false 再进finally (stopLive顺序保证)。
        if (_uiState.value.running) return
        val f = path?.let { File(it) }
        if (f == null || !f.exists() || f.length() <= 44L) { // 44=WAV头最小长度, 无data即视为空
            _uiState.update { it.copy(recordedPath = null) }
            return
        }
        _uiState.update {
            // 异常中断路径: onDone刚写的错误文案优先 (崩溃原因不能被暂存提示盖掉),
            // recordedPath照常露出 → 用户既知道崩了也能把半截录音救出去
            val keepError = it.messageIsError && !it.message.isNullOrBlank()
            it.copy(
                recordedPath = f.absolutePath,
                message = if (keepError) it.message
 else "录音已暂存 (${f.length() / 1024} KB) — 点\"保存录音\"导出",
                messageIsError = it.messageIsError,
            )
        }
    }

    /** 导出暂存录音到用户选的位置 (SAF Uri, 零存储权限) — 成功清暂存, 失败留着可重试 */
    fun saveLiveTo(uri: Uri) {
        val p = _uiState.value.recordedPath
        if (p == null) {
            _uiState.update { it.copy(message = "没有可保存的录音", messageIsError = true) }
            return
        }
        try {
            val src = File(p)
            if (!src.exists()) throw java.io.FileNotFoundException(p)
            val out = openOutput(uri) ?: throw IllegalStateException("无法打开目标位置")
            out.use { o -> src.inputStream().use { it.copyTo(o) } }
            _uiState.update {
                it.copy(
                    recordedPath = null,
                    message = "已保存录音: ${src.name} (${src.length() / 1024} KB)",
                    messageIsError = false,
                )
            }
        } catch (t: Throwable) {
            _uiState.update {
                it.copy(message = "保存录音失败: ${t.message ?: t.javaClass.simpleName}", messageIsError = true)
            }
        }
    }

    /** 停止实时变声 */
    fun stopLive() {
        poller?.cancel()
        // 先置状态再停转换器 (round309): 录音收尾回调在转换线程finally里读running判本会话,
        // 顺序反了会有窗口期把合法回调当陈旧丢弃 (丢一次合法暂存=用户白录)
        _uiState.update { it.copy(running = false, stage = "", message = "已停止实时变声", messageIsError = false) }
        converter?.stop()
    }

    /**
     * f0 提取器接线 (round426): round526 起按 F0 来源分流 — builtin=内置 FCPE /
     * custom=自定义导入 (签名识别 rmvpe/fcpe, 无有效模型回退内置);
     * 构造失败回退 null (= 引擎内建 YIN), 不让实时变声因此崩掉。
     */
    private fun acquireF0(): F0Provider? {
        val settings = SettingsRepositoryImpl()
        val path = models.f0ModelPath
        val useCustom = models.inferF0Source == "custom" && path.isNotEmpty() && File(path).exists()
        val key = if (useCustom) path else "builtin:${models.builtinFcpePath()}"
        f0Provider?.let { if (f0ProviderPath == key) return it }
        f0Provider?.close()
        f0Provider = null
        f0ProviderPath = null
        return try {
            val extractor: F0Provider = if (!useCustom) {
                com.example.kernelsustyleuikit.engine.FcpeF0Extractor(
                    models.builtinFcpePath(),
                    cpuThreads = settings.inferCpuThreads,
                )
            } else {
                when (com.example.kernelsustyleuikit.engine.ModelValidator.detectF0Kind(path)) {
                    "fcpe" -> com.example.kernelsustyleuikit.engine.FcpeF0Extractor(
                        path,
                        cpuThreads = settings.inferCpuThreads,
                    )
                    else -> RmvpeF0Extractor(path, cpuThreads = settings.inferCpuThreads)
                }
            }
            extractor.also {
                f0Provider = it
                f0ProviderPath = key
            }
        } catch (e: Throwable) {
            Log.w(TAG, "f0 模型加载失败, 回退内置 YIN: ${e.message}", e)
            null
        }
    }

    override fun onCleared() {
        converter?.stop()
        f0Provider?.close()
        f0Provider = null
        super.onCleared()
    }

    private companion object {
        private const val TAG = "TyRVC/Live"
    }
}
