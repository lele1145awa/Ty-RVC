package com.example.kernelsustyleuikit.engine

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtEpDevice
import android.os.Build
import com.example.kernelsustyleuikit.templateApp
import java.io.File

/**
 * QNN EP 注册与 provider options — 与探针 ProbeActivity 的 prepareQnnEp/buildEpOpts 等价。
 * soc_model/htp_arch 数值映射取自 onnxruntime-qnn PR#736 权威表。
 */
object Qnn {

    @Volatile
    private var cachedDevices: List<OrtEpDevice>? = null

    /**
     * round461 (③内存压力缓解收尾): burst-off 重试成功后记住"burst 会话级不可用" —
     * 同一会话后续 HTP 打开直接走 burst-off, 不再每模型白付一次注定失败的 burst-on
     * 编译尝试 (失败编译=秒级到数十秒, 两模型会话=双倍)。进程级记忆, 重启再试一次
     * burst-on (证据未定谳前不永久降级)。
     */
    @Volatile
    var burstForcedOff: Boolean = false
        internal set

    /** 测试用: 还原会话级闸门 */
    internal fun resetBurstGate() {
        burstForcedOff = false
    }

    /** 生效 burst = 用户设置 ∧ 会话级闸门未落 (openBackend 由此取值) */
    fun effectiveBurst(burst: Boolean): Boolean = burst && !burstForcedOff

    /** 注册 QNN EP 插件并返回其设备列表; 失败返回空列表 (进程内幂等) */
    fun devices(env: OrtEnvironment): List<OrtEpDevice> {
        cachedDevices?.let { return it }
        synchronized(this) {
            cachedDevices?.let { return it }
            val existing = runCatching { env.epDevices.filter { it.epName == "QNNExecutionProvider" } }.getOrDefault(emptyList())
            if (existing.isEmpty()) {
                val dir = runCatching { QnnRuntimePack.readyDir(templateApp) }.getOrNull() ?: return emptyList()
                try {
                    val vendor = android.system.Os.getenv("ADSP_LIBRARY_PATH").orEmpty()
                    android.system.Os.setenv("ADSP_LIBRARY_PATH", listOf(dir.absolutePath, vendor).filter { it.isNotBlank() }.joinToString(";"), true)
                    env.registerExecutionProviderLibrary("QNNExecutionProvider", File(dir, QnnRuntimePack.PROVIDER).absolutePath)
                } catch (e: Exception) {
                    android.util.Log.w("TyRVC/Engine", "Downloaded QNN provider could not be registered", e)
                    return emptyList()
                } catch (e: LinkageError) {
                    android.util.Log.w("TyRVC/Engine", "Downloaded QNN native load failed", e)
                    return emptyList()
                }
            }
            val found = try {
                env.epDevices.filter { it.epName == "QNNExecutionProvider" }
            } catch (_: Throwable) {
                emptyList()
            }
            if (found.isNotEmpty()) cachedDevices = found
            return found
        }
    }

    /** 构造 QNN EP provider options (与探针一致) */
    fun epOptions(backend: String, fp16: String, burst: Boolean): Map<String, String> {
        // Build.SOC_MODEL 平台类型注解标称NonNull(故直接?:会报USELESS_ELVIS), 但实测
        // JVM/部分机型为null → when(null) NPE (QnnTest抓到) → 先落到真可空变量再兜底
        val socRaw: String? = Build.SOC_MODEL
        val soc = socRaw ?: ""
        val ep = mutableMapOf("backend_type" to backend)
        // SM8475(8+Gen1, 底线机)必须与 SM8450 同映射36 — 它的 Build.SOC_MODEL 实测报
        // "SM8475"(摸底ro.soc.model=SM8475), 落else会把原始串传给QNN的数值枚举 → HTP配置风险;
        // 与下方 htp_arch 的双名处理对称 (round265, 双机跑前审计抓到)
        ep["soc_model"] = when (soc) {
            "SM8650" -> "57"
            "SM8550" -> "43"
            "SM8450", "SM8475" -> "36"
            else -> soc
        }
        if (backend == "htp") {
            when (soc) {
                "SM8650" -> "75"
                "SM8475", "SM8450" -> "69"
                "SM8550" -> "73"
                "SM8750" -> "79"
                else -> null
            }?.let { ep["htp_arch"] = it }
            if (fp16.isNotEmpty()) ep["enable_htp_fp16_precision"] = fp16
            if (burst) ep["htp_performance_mode"] = "burst"
        }
        return ep
    }

    internal fun htpOptions(fp16: String, burst: Boolean): Map<String, String> =
        epOptions("htp", fp16, burst).toMutableMap().apply {
            runCatching { QnnRuntimePack.readyDir(templateApp) }.getOrNull()?.let { dir ->
                remove("backend_type")
                put("backend_path", File(dir, "libQnnHtp.so").absolutePath)
            }
        }
}
