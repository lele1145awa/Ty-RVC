package com.example.kernelsustyleuikit.engine.pthkit

// 适配自 MicMask (Taocrypt/MicMask, GPL-3.0) 的 PthConvert.kt 转换驱动:
//   MicMask 版绑定其 ModelStore/Prefs/双档位/原子安装流; 本移植改为 File 进 File 出
//   (生产=assets/pthkit.zip 先拷 cache 再调用; 单测=直接给 kitZip 路径), 只产 L35 标准档。
// 转换核 PthImport/MiniZip 为逐字移植; pthkit.zip 模板随包 (0 初始化器=无权重无音色内容)。

import ai.onnxruntime.OrtEnvironment
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipInputStream

/**
 * RVC .pth → 可用 ONNX (应用内转换, 零运行时依赖)。
 *
 * 机制: pthkit.zip 预置无权重模板图 (<ver>_<sr>k_L35_{f32,qdq}.onnx + .plan + cal.bin),
 * 解析 .pth 取权重按 plan 注入 → 内置人声特征校准 → int8 QDQ 模型 (省体积提速, ORT/MNN 均可跑)。
 * 输入契约: phone[1,100,768] / pitch[1,100]int64 / pitchf[1,100] → audio (固定100帧窗口)。
 */
object PthConverter {

    class ConvertException(message: String) : Exception(message)

    /** 转换结果: 产物 + 从 .pth config 得知的采样率 (流式模板反推有歧义, 校验/索引必须用它) */
    data class Result(val file: File, val sampleRate: Int, val version: String)

    /** 支持的采样率 (模板覆盖范围) */
    val SUPPORTED_SR = setOf(32000, 40000, 48000)

    /**
     * @param pthFile  源 .pth (新版 PyTorch zip 格式)
     * @param kitZip   pthkit.zip (生产=assets拷到cache的副本; 测试=仓库 assets 路径)
     * @param outOnnx  输出 .onnx (QDQ), 父目录须存在
     * @param threads  校准时 intra-op 线程数
     * @param progress 阶段回调 (读取/校准 N/8/量化/完成)
     * @return 产物文件 + 采样率 + 版本
     */
    /**
     * @param emitF32 (round408): true=产品出 f32 形态 (0.0.166 起默认, 与探针 HTP 实证可跑
     *   形态一致); false=int8 QDQ 形态 (真机 A/B 对照开关, 857 Q/DQ 节点, HTP 编译失败疑嫌)
     * @param zNoise (round433): z 采样噪声系数 (参考式 0.66666; 0.33333=低; 0=关, 输出更净
     *   — 实测关断谱平坦度 -33% 沙音指标)。导入时烘焙进模型 (PthImport.patchZNoise)。
     */
    fun convert(
        pthFile: File, kitZip: File, outOnnx: File, threads: Int = 4,
        emitF32: Boolean = true, zNoise: Float = 0.66666f, progress: (String) -> Unit = {},
    ): Result {
        if (!pthFile.isFile || pthFile.length() == 0L) throw ConvertException("模型文件不存在或为空")
        if (!kitZip.isFile) throw ConvertException("转换工具包缺失 (pthkit.zip)")
        progress("读取 .pth")
        val work = Files.createTempDirectory(outOnnx.parentFile.toPath(), "pthkit-").toFile()
        try {
            PthImport.openPth(pthFile).use { p ->
                val inf = PthImport.info(p)
                if (inf.f0 != 1) throw ConvertException("不支持无音高（f0=0）模型")
                if (inf.version != "v1" && inf.version != "v2") throw ConvertException("不支持的版本 ${inf.version}")
                if (inf.sr !in SUPPORTED_SR) throw ConvertException("不支持的采样率 ${inf.sr}")
                val base = "${inf.version}_${inf.sr / 1000}k"
                val k = "${base}_L35"
                // 从工具包解出本结构所需件 (模板图/配方/校准数据)。
                // round354: 拆分件齐 (<k>_core.plan + core f32/qdq + <k>_f32_sin) → 双模块产物
                //   (主模型=core(L35契约), 配对 <stem>.sin.onnx=正弦模块模板即成品);
                //   否则回落整图流式模板老流程
                val splitNeed = setOf("${k}_core.plan", "${k}_f32_core.onnx", "${k}_qdq_core.onnx", "${k}_f32_sin.onnx")
                val baseNeed = setOf("cal.bin", "$k.plan", "${k}_f32.onnx", "${k}_qdq.onnx")
                val need = baseNeed + splitNeed
                ZipInputStream(kitZip.inputStream().buffered()).use { z ->
                    while (true) {
                        val e = z.nextEntry ?: break
                        if (e.name in need) File(work, e.name).outputStream().use { z.copyTo(it) }
                    }
                }
                val miss = baseNeed.filter { !File(work, it).exists() }
                if (miss.isNotEmpty()) throw ConvertException("转换工具包缺件: ${miss.joinToString()}")
                val useSplit = splitNeed.all { File(work, it).exists() }
                val emb = if (inf.version == "v2") 768 else 256
                val plan = PthImport.parsePlan(
                    File(work, if (useSplit) "${k}_core.plan" else "$k.plan").readText(),
                )
                val w = PthImport.weights(p, plan)
                val cal = PthImport.readCal(File(work, "cal.bin"), emb)
                val env = OrtEnvironment.getEnvironment()
                val tmp = File(work, "tmp_f32.onnx")
                if (useSplit) {
                    progress("转换 (双模块)")
                    PthImport.build(
                        env, plan, w,
                        File(work, "${k}_f32_core.onnx"), File(work, "${k}_qdq_core.onnx"),
                        cal, emb, tmp, outOnnx, threads,
                        progress = { s, _ -> progress(s) },
                        sinTpl = File(work, "${k}_f32_sin.onnx"),
                        // round402 NPU A/B (目标③): 产品对出 f32 形态 (与探针可跑形态一致);
                        // QDQ(857 节点) HTP 编译失败为最大疑嫌 — 回 false 恢复 int8 QDQ
                        emitF32 = emitF32,
                        // round403: 拆分模板全图 INT64→INT32 (QNN 不收 INT64) — pitch 声明 INT32
                        pitchInt32 = true,
                        zNoise = zNoise,
                    )
                    // 配对正弦模块: 纯常量图 = 模板即成品 (与主模型同目录 <stem>.sin.onnx)
                    val sinOut = File(outOnnx.parentFile, outOnnx.name.removeSuffix(".onnx") + ".sin.onnx")
                    File(work, "${k}_f32_sin.onnx").copyTo(sinOut, overwrite = true)
                } else {
                    PthImport.build(env, plan, w, File(work, "${k}_f32.onnx"), File(work, "${k}_qdq.onnx"),
                        cal, emb, tmp, outOnnx, threads,
                        progress = { s, _ -> progress(s) },
                        zNoise = zNoise)
                }
                if (!outOnnx.isFile || outOnnx.length() == 0L) throw ConvertException("转换输出为空")
                return Result(outOnnx, inf.sr, inf.version)
            }
        } finally {
            work.deleteRecursively()
        }
    }
}
