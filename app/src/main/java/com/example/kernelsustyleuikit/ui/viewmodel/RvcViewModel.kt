package com.example.kernelsustyleuikit.ui.viewmodel

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.kernelsustyleuikit.data.repository.ModelRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * RVC 主页 (底栏 Home 与 Settings 之间的独立 tab, round266 用户需求):
 * 按使用配置顺序自上而下组织 — 模型管理(内容/F0/变声) → 转换参数 → 输出。
 *
 * 数据源: 内容/变声模型状态读自 ModelRepository (与 Convert 页同一存储, 天然同步);
 * 转换参数五旋钮由 RvcScreen 接到 InferenceViewModel (与推理设置页同实例, 改动双向同步)。
 */
class RvcViewModel : ViewModel() {

    private val models = ModelRepository()

    data class RvcUiState(
        val contentReady: Boolean = false,
        val contentName: String = "",
        /** round423: 量化(Q/DQ)内容模型 — 已知引入块阶跃颤音/纹理失真, 页内警示换全精度 */
        val contentQuantized: Boolean = false,
        /** f0 模型 (rmvpe.onnx) — 未导入时引擎回退内置 YIN (偶发声调翻转) */
        val f0Ready: Boolean = false,
        val f0Name: String = "",
        /** round526: F0 来源 — true=内置 FCPE (或自定义无效回退内置) / false=自定义 */
        val f0Builtin: Boolean = true,
        /** round433: z 采样噪声档 (导入 .pth 时烘焙) — off/half/ref; round510 默认 high (用户定) */
        val zNoiseLevel: String = "mid",
        val modelReady: Boolean = false,
        val modelName: String = "",
        val modelDetail: String = "",
        val importing: Boolean = false,
        val message: String? = null,
        val messageIsError: Boolean = false,
    )

    private val _uiState = MutableStateFlow(RvcUiState())
    val uiState: StateFlow<RvcUiState> = _uiState.asStateFlow()

    /** 量化检测缓存键 — 同 (路径, 大小, 修改时间) 视为同一份文件内容, 不重扫 */
    private data class QuantKey(val path: String, val length: Long, val lastModified: Long)

    /**
     * round428 卡顿修复: 量化检测缓存 (isQuantizedGraph 流式扫描整个内容模型文件,
     * contentvec 可达 377MB, 一去几百 ms~数秒) — 命中即零扫描, 同文件二次进页直出。
     */
    private val quantCache = ConcurrentHashMap<QuantKey, Boolean>()

    /** 当前内容模型的量化缓存键 — 扫描结果仅当文件未变时回写 (latest-wins, 防乱序) */
    @Volatile
    private var currentQuantKey: QuantKey? = null

    /** 在途量化扫描 (同文件复用, 防进页 init+LifecycleResume 双 refresh 双扫描) */
    private var scanJob: Job? = null
    private var scanningKey: QuantKey? = null

    init {
        refresh()
    }

    /**
     * 回读内容模型与选中变声模型 (导入/管理页返回后调用)。
     * round428 卡顿修复: 本函数只做轻量读 (SharedPreferences 路径 / File.exists / list() 目录对账)
     * 立即上屏; 重活 (量化图流式扫描) 全部下 Dispatchers.IO 异步补写 contentQuantized。
     * f0 模型读取同口径: 仅轻量 File.exists, 校验重活留在 importF0Model 的 IO 管道里。
     */
    fun refresh() {
        val contentPath = models.contentModelPath
        val contentFile = if (contentPath.isNotEmpty()) File(contentPath) else null
        val contentKey = if (contentFile != null && contentFile.exists()) {
            QuantKey(contentPath, contentFile.length(), contentFile.lastModified())
        } else {
            null
        }
        val contentOk = contentKey != null
        val cachedQuant = contentKey?.let { quantCache[it] }
        currentQuantKey = contentKey
        val f0Path = models.f0ModelPath
        val f0Ok = f0Path.isNotEmpty() && File(f0Path).exists()
        val model = models.list().find { it.id == models.selectedId }
        _uiState.update {
            it.copy(
                contentReady = contentOk,
                contentName = if (contentOk) File(contentPath).name else "",
                contentQuantized = cachedQuant ?: false,
                f0Ready = f0Ok,
                f0Name = if (f0Ok) File(f0Path).name else "",
                // round528 插话修 (用户: "选择菜单无法选中自定义选项") — 原判定
                // `|| !f0Ok` 会把"自定义但还没导模型"弹回内置 → 选不中→导入卡不弹→
                // 死锁。选择态=用户原意 (raw inferF0Source); 引擎端无有效自定义模型
                // 时由 createF0Provider 静默回退内置, UI 不抢跑
                f0Builtin = models.inferF0Source != "custom",
                zNoiseLevel = models.zNoiseLevel,
                modelReady = model != null,
                modelName = model?.displayName ?: "",
                modelDetail = if (model != null) {
                    "${model.sampleRate} Hz · ${model.sizeBytes / (1024 * 1024)} MB"
                } else {
                    ""
                },
            )
        }
        // 重活下 IO: 同文件在途扫描直接复用 (快速二次 refresh() 不双扫、不乱序);
        // 扫完 latest-wins 回写 — currentQuantKey 已变 (期间换了文件) 则丢弃旧结果
        if (contentKey != null && cachedQuant == null &&
            (scanningKey != contentKey || scanJob?.isActive != true)
        ) {
            scanningKey = contentKey
            scanJob = viewModelScope.launch(Dispatchers.IO) {
                val quantized = scanQuantized(contentKey)
                if (currentQuantKey == contentKey) {
                    _uiState.update { it.copy(contentQuantized = quantized) }
                }
            }
        }
    }

    /** 量化检测 (重活) — 带缓存; 只在 IO 线程调用 */
    private fun scanQuantized(key: QuantKey): Boolean {
        quantCache[key]?.let { return it }
        val quantized = runCatching {
            com.example.kernelsustyleuikit.engine.ModelValidator.isQuantizedGraph(key.path)
        }.getOrDefault(false)
        quantCache[key] = quantized
        return quantized
    }

    /** 量化检测挂起入口 (内部下 IO) — 导入完成消息需要当场拿到结论时用 */
    private suspend fun detectQuantized(path: String): Boolean {
        val f = File(path)
        return withContext(Dispatchers.IO) {
            scanQuantized(QuantKey(path, f.length(), f.lastModified()))
        }
    }

    /** 导入内容模型 (contentvec/HuBERT): 与 Convert 页共用 ModelRepository.importContentModel */
    fun importContent(uri: Uri) {
        if (_uiState.value.importing) return
        viewModelScope.launch {
            _uiState.update { it.copy(importing = true, message = null, messageIsError = false) }
            try {
                val path = models.importContentModel(uri) { s ->
                    // 进度复用 message 行显示 (导入完成后被最终消息覆盖)
                    _uiState.update { it.copy(message = s) }
                }
                quantCache.clear() // 新文件 → 旧缓存失效
                // round428: 量化判定重活下 IO (导入本身也在 IO), 不挡主线程
                val quantized = detectQuantized(path)
                refresh() // 轻量回读; 量化缓存已热 → contentQuantized 同步上屏
                val warn = if (quantized) {
                    " ⚠ 量化版 — 已知可能导致块阶跃颤音/纹理失真,建议换成全精度或 fp16 模型"
                } else {
                    ""
                }
                _uiState.update {
                    it.copy(
                        importing = false,
                        message = "内容模型已就绪: ${File(path).name}$warn",
                        messageIsError = false,
                    )
                }
            } catch (e: Throwable) {
                Log.e("TyRVC/Rvc", "内容模型导入失败", e)
                _uiState.update {
                    it.copy(
                        importing = false,
                        message = "导入失败: ${e.message ?: e.javaClass.simpleName}",
                        messageIsError = true,
                    )
                }
            }
        }
    }

    /** 导入 f0 模型 (rmvpe.onnx): 与内容模型同管道 (ModelRepository.importF0Model, 内含 rmvpe 冒烟, 全程 IO) */
    /** round433: z 采样噪声档 (off/half/ref) — 下次 .pth 导入时烘焙生效 */
    /** round526 (用户: F0 来源下拉): "builtin"(内置 FCPE) / "custom"(自定义导入) */
    fun setF0Source(source: String) {
        viewModelScope.launch {
            models.inferF0Source = source
            refresh()
        }
    }

    fun setZNoise(level: String) {
        models.zNoiseLevel = level
        _uiState.update { it.copy(zNoiseLevel = level) }
    }

    fun importF0(uri: Uri) {
        if (_uiState.value.importing) return
        viewModelScope.launch {
            _uiState.update { it.copy(importing = true, message = null, messageIsError = false) }
            try {
                val path = models.importF0Model(uri) { s ->
                    // 进度复用 message 行显示 (导入完成后被最终消息覆盖)
                    _uiState.update { it.copy(message = s) }
                }
                refresh()
                // round523 (goal②): 就绪消息带类型徽标 (RMVPE/FCPE 自动识别)
                val kindLabel = try {
                    when (com.example.kernelsustyleuikit.engine.ModelValidator.detectF0Kind(path)) {
                        "fcpe" -> "FCPE"
                        else -> "RMVPE"
                    }
                } catch (_: Throwable) {
                    "?"
                }
                _uiState.update {
                    it.copy(
                        importing = false,
                        message = "F0 模型已就绪: ${File(path).name} ($kindLabel)",
                        messageIsError = false,
                    )
                }
            } catch (e: Throwable) {
                Log.e("TyRVC/Rvc", "F0 模型导入失败", e)
                _uiState.update {
                    it.copy(
                        importing = false,
                        message = "导入失败: ${e.message ?: e.javaClass.simpleName}",
                        messageIsError = true,
                    )
                }
            }
        }
    }
}
