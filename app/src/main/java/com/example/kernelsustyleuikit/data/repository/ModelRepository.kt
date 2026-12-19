package com.example.kernelsustyleuikit.data.repository

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.edit
import com.example.kernelsustyleuikit.engine.ModelValidator
import com.example.kernelsustyleuikit.templateApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/** 模型导入失败; message 为可直接展示给用户的原因 */
class ModelImportException(message: String) : Exception(message)

/** 一个已导入并通过校验的 BYO 模型 */
data class RvcModel(
    val id: String,             // 存储文件名去掉 .onnx
    val displayName: String,    // 导入时的原始文件名
    val filePath: String,       // 应用私有目录绝对路径
    val sizeBytes: Long,
    val importedAt: Long,
    val inputNames: List<String>,
    val outputNames: List<String>,
    val sampleRate: Int,        // 由输出推断 (RVC 帧率 100Hz × 每帧采样数)
)

/**
 * BYO 模型仓库 (Plan B): SAF 导入 → 应用私有目录 → ORT 结构校验 + 试运行 → 索引持久化。
 *
 * 校验标准 = RVC v2 五输入签名 (phone, phone_lengths, pitch, sid, nsff0);
 * 试运行的整数输入先按 INT64 (RVC 标准导出), 若类型不符退 INT32 (本项目拆分导出)。
 * 任何一步失败都会清理半成品文件再抛 [ModelImportException]。
 */
class ModelRepository {

    private val prefs by lazy {
        templateApp.getSharedPreferences("models", Context.MODE_PRIVATE)
    }

    private val modelsDir: File by lazy {
        File(templateApp.filesDir, "models").apply { mkdirs() }
    }

    /** 当前选中的模型 id (持久化) */
    var selectedId: String
        get() = prefs.getString("selected_id", "") ?: ""
        set(value) = prefs.edit { putString("selected_id", value) }

    /** 列出全部已导入模型; 文件已不存在的条目会被自动清理 */
    fun list(): List<RvcModel> {
        val cm = contentModelPath
        if (cm.isNotEmpty() && !File(cm).exists()) contentModelPath = ""
        val fm = f0ModelPath
        if (fm.isNotEmpty() && !File(fm).exists()) f0ModelPath = ""
        val raw = prefs.getString("index", null) ?: return emptyList()
        val arr = try {
            JSONArray(raw)
        } catch (_: Throwable) {
            return emptyList()
        }
        val parsed = (0 until arr.length()).mapNotNull { i ->
            try {
                arr.getJSONObject(i).toModel()
            } catch (_: Throwable) {
                null
            }
        }
        val alive = parsed.filter { File(it.filePath).exists() }
        if (alive.size != parsed.size) writeIndex(alive)
        if (selectedId.isNotBlank() && alive.none { it.id == selectedId }) {
            selectedId = alive.firstOrNull()?.id ?: ""
        }
        return alive
    }

    fun delete(id: String) {
        val remaining = list().filterNot { it.id == id }
        writeIndex(remaining)
        File(modelsDir, "$id.onnx").delete()
        if (selectedId == id) selectedId = remaining.firstOrNull()?.id ?: ""
    }

    /** 内容特征模型 (contentvec/HuBERT ONNX) 路径; 空 = 未导入 */
    var contentModelPath: String
        get() = prefs.getString("content_model", "") ?: ""
        set(value) = prefs.edit { putString("content_model", value) }

    /**
     * 导入内容模型: 拷入私有目录 + 冒烟 (真跑一次 1s 静音 → 期望 [T][768])。
     * 失败清理并抛 [ModelImportException]。
     */
    suspend fun importContentModel(uri: Uri, onStage: (String) -> Unit): String = withContext(Dispatchers.IO) {
        onStage("复制内容模型…")
        val target = File(modelsDir, "content_${System.currentTimeMillis()}.onnx")
        try {
            val input = templateApp.contentResolver.openInputStream(uri)
                ?: throw ModelImportException("无法打开所选文件")
            input.use { ins -> FileOutputStream(target).use { outs -> ins.copyTo(outs) } }
        } catch (e: ModelImportException) {
            throw e
        } catch (e: Throwable) {
            throw ModelImportException("复制文件失败: ${e.message ?: e.javaClass.simpleName}")
        }

        onStage("校验内容模型 (HuBERT 冒烟)…")
        try {
            val extractor = com.example.kernelsustyleuikit.engine.HubertOnnxFeatureExtractor(target.absolutePath)
            try {
                // 1 秒 16kHz 静音冒烟: 结构可跑 + 输出 dim=768
                val feats = extractor.extract(FloatArray(16000))
                if (feats.isEmpty() || feats[0].size != ModelValidator.FEATURE_DIM) {
                    throw ModelImportException(
                        "内容模型输出形状异常: T=${feats.size}, dim=${feats.firstOrNull()?.size ?: 0} (期望 dim=${ModelValidator.FEATURE_DIM})"
                    )
                }
            } finally {
                extractor.close()
            }
        } catch (e: ModelImportException) {
            target.delete()
            throw e
        } catch (e: Throwable) {
            target.delete()
            throw ModelImportException(
                "内容模型不兼容: " + com.example.kernelsustyleuikit.engine.ModelValidator
                    .onnxFormatHint(e.message ?: e.javaClass.simpleName)
            )
        }

        val old = contentModelPath
        if (old.isNotEmpty()) File(old).delete()
        contentModelPath = target.absolutePath
        target.absolutePath
    }

    /** f0 模型 (rmvpe.onnx) 路径; 空 = 未导入 (引擎回退内置 YIN 提取) */
    var f0ModelPath: String
        get() = prefs.getString("f0_model_path", "") ?: ""
        set(value) = prefs.edit { putString("f0_model_path", value) }

    // ---- round526 (用户: fcpe fp16 内置 + F0 来源下拉) ----

    /** F0 来源: "builtin"(内置 FCPE, 默认) | "custom"(自定义导入); 导入 f0 模型自动切 custom */
    var inferF0Source: String
        get() = prefs.getString("f0_source", "builtin") ?: "builtin"
        set(value) = prefs.edit { putString("f0_source", value) }

    /**
     * 内置 FCPE (assets/f0/fcpe_c_v001_fp16.onnx, TorchFCPE MIT 导出件) 首用拷入
     * filesDir 返回绝对路径 (ORT 需真实文件路径); 已就位则直接复用。
     */
    fun builtinFcpePath(): String {
        val dir = File(templateApp.filesDir, "f0")
        val target = File(dir, "fcpe_c_v001_fp16.onnx")
        if (!target.exists() || target.length() == 0L) {
            dir.mkdirs()
            templateApp.assets.open("f0/fcpe_c_v001_fp16.onnx").use { ins ->
                FileOutputStream(target).use { outs -> ins.copyTo(outs) }
            }
        }
        return target.absolutePath
    }

    /**
     * round433/435: z 采样噪声档 (.pth 导入时烘焙, PthImport.patchZNoise) —
     * off=关闭 (更纯净, 沙音少, 默认) / low=低 (0.333) / mid=中 (0.667, 官方参考式) /
     * high=高 (1.0, 稳定性更好)。改档后重导 .pth 生效 (烘焙进模型文件)。
     */
    var zNoiseLevel: String
        // round510/511 (用户: 默认高 → 默认中)
        get() = prefs.getString("z_noise", "mid") ?: "mid"
        set(value) = prefs.edit { putString("z_noise", value) }

    internal fun zNoiseFromLevel(level: String): Float = when (level) {
        // round511 (用户: 中改低/高改中/新高自定/默认中) — 剂量整体右移一档,
        // 新高=1.33333 (0.333 等步长递进自定)
        "low" -> 0.66666f
        "mid" -> 1.0f
        "high" -> 1.33333f
        else -> 0f
    }

    companion object {
        /**
         * round457: z 噪声档位顺序单一来源 (此前 RvcMiuix/RvcMaterial 各持一份
         * listOf("off","low","mid","high") + 标签位置配对, 注释自认"顺序须一致" = 漂移温床)。
         * 顺序 = UI 下拉位置 ↔ 档位值一一对应 (关闭/低/中/高)。
         */
        val Z_NOISE_LEVELS = listOf("off", "low", "mid", "high")

        /** 档位→标签资源 (UI 两形态共用, 标签与档位位置漂移归零) */
        fun zNoiseLabelRes(level: String): Int = when (level) {
            "low" -> com.example.kernelsustyleuikit.R.string.rvc_znoise_low
            "mid" -> com.example.kernelsustyleuikit.R.string.rvc_znoise_mid
            "high" -> com.example.kernelsustyleuikit.R.string.rvc_znoise_high
            else -> com.example.kernelsustyleuikit.R.string.rvc_znoise_off
        }
    }
    /**
     * 导入 f0 模型: 拷入私有目录 + 按 ONNX 输入签名识别类型 (round523 goal②:
     * rmvpe [1,128,T] / fcpe [1,T,1]) 各用其提取器冒烟 (1s 静音)。失败清理并抛
     * [ModelImportException]。成功即切 f0 来源为 custom (round526)。
     */
    suspend fun importF0Model(uri: Uri, onStage: (String) -> Unit): String = withContext(Dispatchers.IO) {
        onStage("复制 F0 模型…")
        val target = File(modelsDir, "f0_${System.currentTimeMillis()}.onnx")
        try {
            val input = templateApp.contentResolver.openInputStream(uri)
                ?: throw ModelImportException("无法打开所选文件")
            input.use { ins -> FileOutputStream(target).use { outs -> ins.copyTo(outs) } }
        } catch (e: ModelImportException) {
            throw e
        } catch (e: Throwable) {
            throw ModelImportException("复制文件失败: ${e.message ?: e.javaClass.simpleName}")
        }

        onStage("识别 F0 模型类型…")
        val kind = try {
            com.example.kernelsustyleuikit.engine.ModelValidator.detectF0Kind(target.absolutePath)
        } catch (e: Throwable) {
            target.delete()
            throw ModelImportException(
                "F0 模型不兼容: " + com.example.kernelsustyleuikit.engine.ModelValidator
                    .onnxFormatHint(e.message ?: e.javaClass.simpleName)
            )
        }

        onStage("校验 F0 模型 ($kind 冒烟)…")
        try {
            // 1 秒 16kHz 静音试跑 (round523: rmvpe/fcpe 各用其提取器; 坏图在此炸形状/签名)
            val extractor: com.example.kernelsustyleuikit.engine.F0Provider = when (kind) {
                "fcpe" -> com.example.kernelsustyleuikit.engine.FcpeF0Extractor(target.absolutePath)
                else -> com.example.kernelsustyleuikit.engine.RmvpeF0Extractor(target.absolutePath)
            }
            try {
                extractor.extract(FloatArray(16000))
            } finally {
                extractor.close()
            }
        } catch (e: ModelImportException) {
            target.delete()
            throw e
        } catch (e: Throwable) {
            target.delete()
            throw ModelImportException(
                "F0 模型不兼容: " + com.example.kernelsustyleuikit.engine.ModelValidator
                    .onnxFormatHint(e.message ?: e.javaClass.simpleName)
            )
        }

        val old = f0ModelPath
        if (old.isNotEmpty()) File(old).delete()
        f0ModelPath = target.absolutePath
        inferF0Source = "custom" // round526: 导入即切自定义源
        target.absolutePath
    }

    /**
     * 导入: SAF Uri → 私有目录 → 结构校验 + 试运行 → 写索引。
     * .pth (round326 MicMask移植): 先应用内转换 (PthConverter, pthkit模板) 再按 ONNX 流程登记。
     * 失败时清理半成品并抛 [ModelImportException]。
     */
    suspend fun importFrom(uri: Uri, onStage: (String) -> Unit): RvcModel = withContext(Dispatchers.IO) {
        // 1. 取原始文件名
        // round386 bug: 旧回退名硬编码 ".onnx" → DISPLAY_NAME 取不到的 Uri (file:// 等)
        // 下 .pth 被误判成 ONNX 直投校验 ("这不是有效的ONNX") — 回退先用 uri 真实段名;
        // Windows file:// 的 lastPathSegment 是【整条反斜杠路径】→ 按 / 与 \ 双分隔取段
        var displayName = uri.lastPathSegment
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.takeIf { it.isNotBlank() && !it.contains(':') && !it.contains('/') && !it.contains('\\') }
            ?: "model_${System.currentTimeMillis()}.onnx"
        templateApp.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) c.getString(idx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
            }
        }

        if (displayName.endsWith(".pth", ignoreCase = true)) {
            return@withContext importPth(uri, displayName, onStage)
        }

        //1.5 内容去重: 同一文件(或字节内容完全相同)重复导入 → 直接返回已有条目,
        //     防止列表出现 dup_rvc / dup_rvc-2 这种同内容重复行;
        //     同名不同内容不受影响 — 先比字节数(快)再比sha256(准)
        val srcFingerprint = runCatching {
            val md = java.security.MessageDigest.getInstance("SHA-256")
            var bytes = 0L
            val ins = templateApp.contentResolver.openInputStream(uri)
                ?: throw ModelImportException("无法打开所选文件")
            ins.use {
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = it.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                    bytes += n
                }
            }
            bytes to md.digest().joinToString("") { b -> "%02x".format(b) }
        }.getOrNull()
        val dup = srcFingerprint?.let { (srcBytes, srcHash) ->
            list().firstOrNull { m ->
                m.sizeBytes == srcBytes && File(m.filePath).exists() && sha256(File(m.filePath)) == srcHash
            }
        }

        if (dup == null) {
        // 2. 拷贝到应用私有目录 (重名自动加序号)
        onStage("复制模型文件…")
        val base = displayName.substringBeforeLast('.', "model").ifBlank { "model" }
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
        var target = File(modelsDir, "$base.onnx")
        var seq = 1
        while (target.exists()) {
            target = File(modelsDir, "$base-${++seq}.onnx")
        }
        try {
            val input = templateApp.contentResolver.openInputStream(uri)
                ?: throw ModelImportException("无法打开所选文件")
            input.use { ins -> FileOutputStream(target).use { outs -> ins.copyTo(outs) } }
        } catch (e: ModelImportException) {
            throw e
        } catch (e: Throwable) {
            throw ModelImportException("复制文件失败: ${e.message ?: e.javaClass.simpleName}")
        }

        // 3. 校验 + 试运行; 失败清理
        try {
            val model = validate(target, displayName, onStage)
            val idx = list()
            writeIndex(idx + model)
            if (selectedId.isBlank()) selectedId = model.id
            model
        } catch (e: Throwable) {
            target.delete()
            throw if (e is ModelImportException) e
            else ModelImportException("导入失败: ${e.message ?: e.javaClass.simpleName}")
        }
        } else {
            onStage("已存在相同内容的模型")
            if (selectedId.isBlank()) selectedId = dup.id
            dup
        }
    }

    /**
     * .pth 导入 (round326 MicMask移植): 拷源 → 应用内转换 (PthConverter/pthkit模板, 需数秒) →
     * 以【转换产物】做内容去重 → 落位 → 校验 (采样率来自 .pth config, 流式模板无法反推) → 写索引。
     * 失败清理半成品; 转换错误人话由 PthConverter 抛出, 此处包装为 ModelImportException。
     */
    private suspend fun importPth(uri: Uri, displayName: String, onStage: (String) -> Unit): RvcModel {
        onStage("复制 .pth …")
        val tmpPth = File(templateApp.cacheDir, "import_${System.currentTimeMillis()}.pth")
        val staged = File(modelsDir, ".pth-stage-${System.currentTimeMillis()}.onnx")
        // round386 bug修复: PthConverter 拆分产物 = 主模型 + 配对 .sin.onnx —
        // 落位/清理必须【成对】处理, 否则 validate 找不到 <base>.sin.onnx,
        // .pth 导入 100% 报"拆分主模型需要配对正弦模块"
        val stagedSin = File(staged.path.removeSuffix(".onnx") + ".sin.onnx")
        var placed: File? = null
        var placedSin: File? = null
        try {
            val input = templateApp.contentResolver.openInputStream(uri)
                ?: throw ModelImportException("无法打开所选文件")
            input.use { ins -> FileOutputStream(tmpPth).use { outs -> ins.copyTo(outs, 1 shl 20) } }

            val kit = kitZipFile()
            onStage("转换 .pth → ONNX (应用内, 需数秒)…")
            val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
            val r = com.example.kernelsustyleuikit.engine.pthkit.PthConverter
                .convert(tmpPth, kit, staged, threads, zNoise = zNoiseFromLevel(zNoiseLevel)) { s -> onStage("转换: $s") }

            // 内容去重 (以转换产物为准: 同 .pth 重转产物字节确定 → 恒等)
            val srcBytes = staged.length()
            val srcHash = sha256(staged)
            val dup = list().firstOrNull { m ->
                m.sizeBytes == srcBytes && File(m.filePath).exists() && sha256(File(m.filePath)) == srcHash
            }
            if (dup != null) {
                staged.delete()
                stagedSin.delete()
                onStage("已存在相同内容的模型")
                if (selectedId.isBlank()) selectedId = dup.id
                return dup
            }

            // 落位 (重名加序号, 与 ONNX 流程同规则) — 主模型与配对 .sin.onnx 成对落位
            val base = displayName.substringBeforeLast('.', "model").ifBlank { "model" }
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
            var target = File(modelsDir, "$base.onnx")
            var seq = 1
            while (target.exists()) {
                target = File(modelsDir, "$base-${++seq}.onnx")
            }
            if (!staged.renameTo(target)) {
                staged.copyTo(target, overwrite = true)
                staged.delete()
            }
            placed = target
            if (stagedSin.exists()) {
                val targetSin = File(target.path.removeSuffix(".onnx") + ".sin.onnx")
                if (!stagedSin.renameTo(targetSin)) {
                    stagedSin.copyTo(targetSin, overwrite = true)
                    stagedSin.delete()
                }
                placedSin = targetSin
            }

            val model = validate(target, displayName, onStage, knownSampleRate = r.sampleRate)
            val idx = list()
            writeIndex(idx + model)
            if (selectedId.isBlank()) selectedId = model.id
            return model
        } catch (e: ModelImportException) {
            staged.delete()
            stagedSin.delete()
            placed?.delete()
            placedSin?.delete()
            throw e
        } catch (e: Throwable) {
            staged.delete()
            stagedSin.delete()
            placed?.delete()
            placedSin?.delete()
            throw ModelImportException(
                ".pth 转换失败: ${e.message ?: e.javaClass.simpleName}"
            )
        } finally {
            tmpPth.delete()
        }
    }

    private fun kitZipFile(): File =
        com.example.kernelsustyleuikit.engine.pthkit.PthKitAsset.cached(templateApp)

    private fun sha256(file: File): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { ins ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { b -> "%02x".format(b) }
    }

    private fun validate(file: File, displayName: String, onStage: (String) -> Unit, knownSampleRate: Int = 0): RvcModel {
        // 校验逻辑已抽到 engine/ModelValidator (纯JVM, 供单测); 此处仅包装异常并组装索引条目
        val v = try {
            ModelValidator.validate(file.absolutePath, onStage, knownSampleRate)
        } catch (e: ModelValidator.ValidationException) {
            throw ModelImportException(e.message ?: "模型校验失败")
        }
        return RvcModel(
            id = file.name.removeSuffix(".onnx"),
            displayName = displayName,
            filePath = file.absolutePath,
            sizeBytes = file.length(),
            importedAt = System.currentTimeMillis(),
            inputNames = v.inputNames,
            outputNames = v.outputNames,
            sampleRate = v.sampleRate,
        )
    }

    // ---- 索引持久化 (SharedPreferences + org.json, 零额外依赖) ----

    private fun writeIndex(models: List<RvcModel>) {
        val arr = JSONArray()
        models.forEach { m ->
            arr.put(JSONObject().apply {
                put("id", m.id)
                put("name", m.displayName)
                put("path", m.filePath)
                put("size", m.sizeBytes)
                put("at", m.importedAt)
                put("inputs", JSONArray(m.inputNames))
                put("outputs", JSONArray(m.outputNames))
                put("sr", m.sampleRate)
            })
        }
        prefs.edit { putString("index", arr.toString()) }
    }

    private fun JSONObject.toModel() = RvcModel(
        id = getString("id"),
        displayName = getString("name"),
        filePath = getString("path"),
        sizeBytes = getLong("size"),
        importedAt = getLong("at"),
        inputNames = getJSONArray("inputs").toStringList(),
        outputNames = getJSONArray("outputs").toStringList(),
        sampleRate = getInt("sr"),
    )

    private fun JSONArray.toStringList(): List<String> =
        (0 until length()).map { getString(it) }
}
