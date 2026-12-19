package com.example.kernelsustyleuikit.probe

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEpDevice
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.os.Build
import android.util.Log
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.abs
import com.example.kernelsustyleuikit.engine.AudioDecoder
import com.example.kernelsustyleuikit.engine.F0Extractor
import com.example.kernelsustyleuikit.engine.FeatureExtractor
import com.example.kernelsustyleuikit.engine.RvcEngine
import kotlinx.coroutines.runBlocking

/**
 * 引擎可行性探针 (真机实验台), 输出到 logcat(tag=Probe) 与本界面:
 *  [1] 微型图冒烟: CPU / QNN-CPU / QNN-HTP / QNN-GPU
 *  [2] MEDIADECODE: 手写 MediaCodec 排空循环解 probe_tone.mp3 (引擎输入链路真机首验)
 *  [3] RVC 真模型: CPU基线 / WHOLE-F160(整模型HTP定案) / CTX-GEN+LOAD(冷启动) / GPU / QNNCPU
 *  [4] ENGINE: 引擎E2E cpu (时长/基频Goertzel/有限性)
 *  [5] ENGINE-HTP: 引擎级 NPU + context缓存 (#1 GEN / #2 LOAD, cos12 一致性)
 * 推荐启动: sh tyrvc-probe.sh (自动装旗标APK, 回传 /sdcard/3.txt)
 * 或: adb shell am start -n com.tyrvc.mma/com.example.kernelsustyleuikit.probe.ProbeActivity
 */
class ProbeActivity : Activity() {

    private lateinit var logView: TextView
    private lateinit var scrollView: ScrollView
    private var qnnDevices: List<OrtEpDevice> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        logView = TextView(this).apply {
            setPadding(40, 80, 40, 40)
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
        }
        // 输出可达数百行: 裸 TextView 超屏即截断, 前段实验结果在"非root手动截图"路径下会丢
        // (脚本走 logcat 不受影响) → 包 ScrollView 并在 append 时跟随最新行
        scrollView = ScrollView(this).apply { addView(logView) }
        setContentView(scrollView)
        // 探针全程≈5分钟 > 常见息屏超时(30-60s) → 保持亮屏, 否则中途息屏会被误以为跑完了
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // API35+ 且 targetSdk≥35 强制 edge-to-edge → 裸ScrollView内容画到状态栏/挖孔底下,
        // 给容器补 systemBars inset (否则头部横幅/ENV/存储行被遮, 截图也缺角)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(scrollView) { v, insets ->
            val b = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            v.setPadding(40, b.top + 80, 40, b.bottom + 40)
            insets
        }
        appendLine("=== Ty_RVC Engine Probe ===")
        // round410 HTP 判决模式 (tyrvc-htp-judge.sh): mode=judge 只跑判决段
        // (QNN注册微型图 + 探针对参考 + ENGINE-LIVE-PTH 产品对), 跳过研究矩阵段 —
        // 目标③ 真机判决专用, 输出聚焦"编译/数值/延迟"三问
        val probeMode = (intent?.getStringExtra("mode") ?: "full").lowercase()
        appendLine("mode: $probeMode" + if (probeMode == "judge") " (HTP判决段)" else "")
        appendLine("device: ${Build.MODEL} / ${Build.HARDWARE} / API ${Build.VERSION.SDK_INT}")

        // ADSP_LIBRARY_PATH = DSP 侧 skel 库搜索路径 (分号分隔)。
        // 只写 nativeLibDir 时 device 能建但分区回 CPU: skel 还要解析它链接的
        // vendor/system 库 → 必须带全 vendor 兜底 (itsallgoody 修复#2)。
        val adsp = runCatching { android.system.Os.getenv("ADSP_LIBRARY_PATH") }.getOrNull()
        appendLine("[QNN] ADSP_LIBRARY_PATH(app): ${adsp ?: "(unset)"}")

        // 防重复启动: 旋转/窗口重建/重复am start都会再走onCreate — 两份探针并发会
        // 同时拷同一个模型文件(写坏)且日志交错 → 首启后仅提示, 数据看logcat/脚本抓取
        if (probeStarted) {
            appendLine("(探测已在运行, 忽略重复启动 — 结果看logcat/脚本抓取)")
        } else {
            probeStarted = true
            // 全新启动清旧落盘结果 (轮次隔离; 重复启动路径不删, 保留运行中的输出)
            runCatching { File(filesDir, "probe_out.txt").delete() }
            thread(name = "probe") {
                // 0.0.35 保险: 任何未捕获异常(含 OOM Error)写入日志并正常收尾,
                // 让脚本抓到 FATAL 而不是 App 静默闪退
                try {
                    runProbes(probeMode)
                } catch (t: Throwable) {
                    Log.e("Probe", "FATAL in probe thread", t)
                    appendLine("FATAL: ${t.javaClass.simpleName}: ${t.message}")
                } finally {
                    appendLine("=== done ===")
                    // 完成即放行: 否则用户重跑(脚本已logcat -c清了旧done)会被"已在运行"挡住
                    // → 脚本干等480s超时; 置false后重跑=全新执行
                    probeStarted = false
                }
            }
        }
    }

    companion object {
        /** 进程内只允许一次探针执行 (onCreate 可能被旋转/重建多次触发) */
        @Volatile
        private var probeStarted = false
    }

    private fun appendLine(s: String) {
        Log.i("Probe", s)
        // 落盘 (0.0.82): logcat主缓冲是与全系统共享的 — 0.0.81实测被 ORT verbose + 系统日志
        // (PowerInsight等) 冲掉前约4分钟 (ENV/stage1/A·B/CPU/HTP-BST/WHOLE-F160 判定行全丢,
        // 而脚本的 -G4M 对共享缓冲无效或未生效) → 每行同时追加到文件, 与缓冲生命周期无关;
        // 脚本用 su cat 读取 (两台测机均已root)。逐行开销 µs 级, 相对秒级实验可忽略。
        runCatching {
            FileOutputStream(File(filesDir, "probe_out.txt"), true)
                .use { it.write((s + "\n").toByteArray()) }
        }
        runOnUiThread {
            logView.append(s + "\n")
            scrollView.post { scrollView.fullScroll(android.view.View.FOCUS_DOWN) }
        }
    }

    private fun runProbes(mode: String = "full") {
        val judgeOnly = mode == "judge" // round410: HTP 判决模式 — 只跑判决段
        // ---- 环境检查: 计时类指标(cold/warm/pipe)对电量/温度敏感 — 失真时数字要带保留解读
        // (cos/maxDiff 是数值指标不受影响; 这里只 WARN 不中断, 由用户判断是否重跑)
        try {
            val pct = (getSystemService(android.content.Context.BATTERY_SERVICE) as android.os.BatteryManager)
                .getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
            appendLine("[ENV] 电量 ${pct}%")
            if (pct in 1..29) appendLine("[ENV] WARN: 电量<30% — cold/warm计时可能因降频失真")
        } catch (e: Throwable) {
            appendLine("[ENV] 电量检查跳过: ${e.message}")
        }
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val t = (getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager)
                    .currentThermalStatus
                appendLine("[ENV] 热状态=$t (0=正常)")
                if (t != 0) appendLine("[ENV] WARN: 设备已发热 — 计时指标可能被限频拉长")
            }
        } catch (e: Throwable) {
            appendLine("[ENV] 热状态检查跳过: ${e.message}")
        }

        // ---- 阶段1: 微型图 ----
        val modelBytes = assets.open("probe.onnx").readBytes()
        val input = FloatArray(64) { ((it % 7) - 3) * 0.1f }
        val cpuOut = probeOne("CPU-ORT ", null, modelBytes, input)

        if (prepareQnnEp()) {
            probeOne("QNN-CPU ", mapOf("backend" to "cpu"), modelBytes, input, cpuOut)
            probeOne("QNN-HTP ", mapOf("backend" to "htp"), modelBytes, input, cpuOut)
            probeOne("QNN-GPU ", mapOf("backend" to "gpu"), modelBytes, input, cpuOut)
        } else {
            appendLine("[QNN-*] SKIP: QNN EP 插件注册失败")
        }

        // ---- 阶段1.5: 压缩音频解码 (手写 MediaExtractor+MediaCodec 排空循环, 真机首验) ----
        if (judgeOnly) appendLine("[MODE] judge: 跳过 MEDIADECODE") else mediaDecodeProbe()

        // ---- 阶段2: RVC 真模型 ----
        rvcProbe(mode)
    }

    /**
     * 压缩音频解码探针: experimentalAssets/probe_tone.mp3 → AudioDecoder。
     * 这是引擎输入链路中唯一未被 PC 单测覆盖的路径 (MediaCodec 仅 Android),
     * 同时覆盖 WavException→MediaCodec 兜底所依赖的排空循环。
     */
    private fun mediaDecodeProbe() {
        appendLine("--- MEDIADECODE: probe_tone.mp3 → AudioDecoder ---")
        try {
            val tmp = File(cacheDir, "probe_tone.mp3")
            assets.open("probe_tone.mp3").use { ins ->
                tmp.outputStream().use { outs -> ins.copyTo(outs) }
            }
            val t0 = System.nanoTime()
            val pcm = AudioDecoder.decode(tmp.absolutePath)
            val ms = (System.nanoTime() - t0) / 1e6
            val dur = pcm.samples.size.toDouble() / pcm.sampleRate
            var finite = true
            var peak = 0f
            for (v in pcm.samples) {
                if (!v.isFinite()) {
                    finite = false
                    break
                }
                val a = abs(v)
                if (a > peak) peak = a
            }
            appendLine(
                "[MEDIADECODE] sr=%d frames=%d dur=%.2fs peak=%.3f finite=%b elapsed=%.0fms".format(
                    Locale.US, pcm.sampleRate, pcm.samples.size, dur, peak, finite, ms
                )
            )
            if (pcm.sampleRate !in 8000..96000) appendLine("[MEDIADECODE] WARN: 采样率异常 sr=${pcm.sampleRate}")
            if (dur < 1.5 || dur > 2.6) appendLine("[MEDIADECODE] WARN: 时长应≈2.0s (含mp3编码器padding), 实际=$dur")
            if (!finite) appendLine("[MEDIADECODE] WARN: 含非有限值")
            if (peak < 0.01f) appendLine("[MEDIADECODE] WARN: 几乎静音 (排空循环可能取错缓冲)")
        } catch (e: Throwable) {
            Log.e("Probe", "mediaDecode failed", e)
            appendLine("[MEDIADECODE] FAIL: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /**
     * 大模型走文件路径创建 session (0.0.35): 0.0.34 用 readBytes 同时驻留 3 个模型
     * (~235MB) 爆默认 256MB 堆 → OOM 闪退。文件版由 native 侧流式读取, Java 堆零占用。
     * 文件名带 versionCode: 版本升级模型变更自动失效; 旧版本残留文件顺带清理。
     */
    private fun modelPath(name: String): String {
        val suffix = ".${com.example.kernelsustyleuikit.BuildConfig.VERSION_CODE}"
        val cur = File(filesDir, "$name$suffix")
        // 只清理旧版本残留(不同 versionCode 后缀)。按 cur.name 判定会把同版本
        // 其它模型误删 — 0.0.35 实测: 拷完 rvc_core 时把 rvc_sin 删了 → NO_SUCHFILE
        // round414: 内置 .pth 拷贝 (shaoyu-xiaoqiu.pth.<code>) 同样按版本清理, 防 57MB 残留堆积
        filesDir.listFiles()?.forEach { f ->
            if ((f.name.startsWith("rvc_") || f.name.startsWith("shaoyu-xiaoqiu.pth.")) && !f.name.endsWith(suffix)) f.delete()
        }
        if (!cur.exists()) {
            appendLine("[RVC] copying $name -> filesDir ...")
            assets.open(name).use { ins ->
                FileOutputStream(cur).use { outs -> ins.copyTo(outs) }
            }
            val sz = cur.length()
            val human = if (sz >= 1024 * 1024) "${sz / (1024 * 1024)} MB" else "${sz / 1024} KB"
            appendLine("[RVC] copied $name ($human)")
        }
        return cur.absolutePath
    }

    /** 构造 QNN EP 官方选项: backend_type + soc_model + htp_arch (htp 时) */
    private fun buildEpOpts(qnnOpts: Map<String, String>): Map<String, String> {
        val ep = qnnOpts.toMutableMap()
        val backend = ep.remove("backend") ?: "htp"
        ep["backend_type"] = backend
        // 数值路径绕过字符串解析 (上游 PR#736: 旧逻辑 stoi 抛异常静默回退 UNKNOWN(0)
        // → 触发硬件自动检测 → 某些 soc_id 变体检测失败 = INVALID_CONFIG)
        // SM8650 → Qnn_SocModel_t 57 (PR#736 权威映射表)
        ep["soc_model"] = when (Build.SOC_MODEL) {
            "SM8650" -> "57"
            "SM8550" -> "43"
            "SM8450" -> "36"
            else -> Build.SOC_MODEL
        }
        if (backend == "htp") {
            val arch = when (Build.SOC_MODEL) {
                "SM8650" -> "75"
                "SM8475", "SM8450" -> "69"
                "SM8550" -> "73"
                "SM8750" -> "79"
                else -> null
            }
            if (arch != null) ep["htp_arch"] = arch
            // 0.0.32 实测: 键=1 与 =0 数值逐位相同(audio cos 均 0.99991), 但两者 warm 都 ~1250ms,
            // 而 0.0.26 不传键时 warm=427ms → 疑似"键存在即 3 倍拖慢"。AAR 解析逻辑与 ort-qnn
            // main 分支不符(logcat 走 ParseBoolOption, main 是 537 行手写解析), 静态无法定论,
            // 0.0.33 同场 A/B 定档: 键="1"(对照) / 缺键(快档假设)。键 "fp16" 仅本探针使用。
            val fp16 = ep.remove("fp16")
            if (fp16 != null) ep["enable_htp_fp16_precision"] = fp16
        }
        appendLine("[QNN] ep opts: $ep")
        return ep
    }

    /** 注册 QNN EP 插件库并发现设备 (进程内一次) */
    private fun prepareQnnEp(): Boolean {
        return try {
            val env = OrtEnvironment.getEnvironment()
            // 取自插件包 ai.onnxruntime.qnnpluginep.QnnPluginEpLibraryKt (编译期常量, 反编译确认)
            val epName = "QNNExecutionProvider"
            val libPath = "libonnxruntime_providers_qnn.so"
            try {
                env.registerExecutionProviderLibrary(epName, libPath)
                appendLine("[QNN] registered: $epName -> $libPath")
            } catch (e: Throwable) {
                appendLine("[QNN] register note: ${e.message}")
            }
            val devices = env.epDevices
            appendLine("[QNN] discovered EPs: " + devices.joinToString { it.epName })
            val qnn = devices.filter { it.epName == epName }
            if (qnn.isEmpty()) {
                appendLine("[QNN] FAIL: 注册后仍未发现 $epName 设备")
                false
            } else {
                qnnDevices = qnn
                appendLine("[QNN] QNN devices: ${qnn.size}, ready")
                true
            }
        } catch (e: Throwable) {
            Log.e("Probe", "prepareQnnEp failed", e)
            appendLine("[QNN] FAIL: ${e.message ?: e.javaClass.simpleName}")
            false
        }
    }

    @Suppress("UNCHECKED_CAST") // res[0].value 平台类型; 微型图输出恒为 [1,N] float
    private fun probeOne(
        label: String,
        qnnOpts: Map<String, String>?,
        modelBytes: ByteArray,
        input: FloatArray,
        reference: FloatArray? = null,
    ): FloatArray? {
        var sessionOptions: OrtSession.SessionOptions? = null
        return try {
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions()
            sessionOptions = opts
            if (qnnOpts != null) {
                if (qnnDevices.isEmpty()) throw IllegalStateException("QNN EP not prepared")
                opts.addExecutionProvider(qnnDevices, buildEpOpts(qnnOpts))
            }
            val t0 = System.nanoTime()
            val out = env.createSession(modelBytes, opts).use { session ->
                val buf = ByteBuffer.allocateDirect(input.size * 4)
                    .order(ByteOrder.nativeOrder()).asFloatBuffer()
                buf.put(input).rewind()
                val tensor = OnnxTensor.createTensor(env, buf, longArrayOf(1, 64))
                try {
                    session.run(mapOf("x" to tensor)).use { res ->
                        (res[0].value as Array<FloatArray>)[0].copyOf()
                    }
                } finally {
                    tensor.close()
                }
            }
            val ms = (System.nanoTime() - t0) / 1e6
            val diff = reference?.let { r ->
                out.zip(r).map { (a, b) -> abs(a - b) }.maxOrNull()
            }
            val diffStr = diff?.let { "  maxDiff=%.2e".format(Locale.US, it) } ?: ""
            appendLine("[%s] OK %8.2f ms%s".format(Locale.US, label, ms, diffStr))
            out
        } catch (e: Throwable) {
            Log.e("Probe", "$label failed", e)
            appendLine("[$label] FAIL: ${e.message ?: e.javaClass.simpleName}")
            null
        } finally {
            try { sessionOptions?.close() } catch (_: Throwable) {}
        }
    }

    // ================= 阶段2: RVC 真模型 =================

    private fun fTensor(env: OrtEnvironment, data: FloatArray, shape: LongArray): OnnxTensor {
        val buf = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        buf.put(data).rewind()
        return OnnxTensor.createTensor(env, buf, shape)
    }

    private fun lTensor(env: OrtEnvironment, data: LongArray, shape: LongArray): OnnxTensor {
        val buf = ByteBuffer.allocateDirect(data.size * 8).order(ByteOrder.nativeOrder()).asLongBuffer()
        buf.put(data).rewind()
        return OnnxTensor.createTensor(env, buf, shape)
    }

    private fun iTensor(env: OrtEnvironment, data: IntArray, shape: LongArray): OnnxTensor {
        val buf = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asIntBuffer()
        buf.put(data).rewind()
        return OnnxTensor.createTensor(env, buf, shape)
    }

    /** RVC 探针: EP context cache GEN/LOAD + 整模型HTP + 引擎E2E (cpu/htp缓存/长音频) + 媒体解码 */
    private fun rvcProbe(mode: String = "full") {
        val judgeOnly = mode == "judge" // round410: HTP 判决模式 — 只跑判决段
        // 版本号取 BuildConfig 动态注入 — 硬编码会像0.0.64那样在升版后变成谎报
        appendLine("--- RVC ${com.example.kernelsustyleuikit.BuildConfig.VERSION_NAME}: ctx cache + whole-on-HTP(f16=0) + ENGINE E2E (cpu/htp缓存/长音频) + MEDIADECODE, T=256 = 2.56s audio ---")
        // 存储预检: 装机后 filesDir 还要拷模型≈225MB (whole112+core112+sin0.5) —
        // 不足则拷贝抛异常 → 模型缺失探针全废, 提前WARN给出判断依据
        try {
            val freeMb = android.os.StatFs(filesDir.path).availableBytes / (1024 * 1024)
            appendLine("[RVC] filesDir 可用存储 ${freeMb}MB (模型拷贝需≈225MB)")
            if (freeMb < 400) appendLine("[RVC] WARN: 存储可能不足(<400MB) — 拷贝失败会致模型缺失")
        } catch (e: Throwable) {
            appendLine("[RVC] 存储预检跳过: ${e.message}")
        }
        val aPath = modelPath("rvc_sin.onnx")
        val bPath = modelPath("rvc_core.onnx")
        appendLine("[RVC] A(sine)=${File(aPath).length() / 1024} KB, B(core)=${File(bPath).length() / (1024 * 1024)} MB")

        val t = 256
        val rng = java.util.Random(42)
        val phone = FloatArray(t * 768) { (rng.nextGaussian() * 0.1).toFloat() }
        val lengths = intArrayOf(t)
        val pitch = IntArray(t) { rng.nextInt(256) }
        val nsff0 = FloatArray(t) { 80f + rng.nextFloat() * 300f }
        val sid = intArrayOf(0)

        // round410 judge 模式: 研究矩阵段(相位链A/CPU基线/SIN-HTP/HTP-BST/WHOLE/CTX)整体
        // 跳过 — 判决段(ENGINE-SPLIT + ENGINE-LIVE-PTH)自带 CPU 参照; 基线变量跳过时给空值
        // (消费点都在跳过块内)。判决=三问: HTP编译? 数值cos? 300ms?
        var add4: FloatArray? = null
        var aWarm = 0.0
        var bRef: List<FloatArray>? = null
        var wPath: String? = null // rvc_whole 路径 (研究段才拷贝; 判决段不拷 133MB)
        if (!judgeOnly) {
            // A: 相位链只在 CPU 跑 (fp32; 离线已验证 A→B 与原模型逐位等价)
            val aRes = runSineA(aPath, nsff0) ?: return
            add4 = aRes.first
            aWarm = aRes.second[1]

            // CPU 基线 (WHOLE/CPU-W 对照已裁: 427 问题已 moot, 时长预算让给 ctx cache)
            bRef = benchRvc("RVC-CPU    ", null, bPath, phone, lengths, pitch, sid, nsff0, add4, null, aWarm)
        }

        if (qnnDevices.isNotEmpty()) {
          if (!judgeOnly) {
            // [SIN-HTP] 正弦激励子图 A/B (round374 定案件): l_sin_gen 在 HTP 的数值
            // — "整图崩 / 引擎链崩"的统一根因判据 (详见 benchSineHtp KDoc)
            benchSineHtp(aPath, add4!!, nsff0)
            // 生产配置基线: htp+burst (≈277ms warm, cos≈0.99991)
            benchRvc("RVC-HTP-BST", mapOf("backend" to "htp", "htp_performance_mode" to "burst"), bPath, phone, lengths, pitch, sid, nsff0, add4, bRef, aWarm)
            // Plan-B 定案实验: BYO整模型(含sine链)直上HTP + fp16关(fp16键经probe映射到enable_htp_fp16_precision)。
            // cos≈1 → 用户整模型可走HTP, 500ms线对BYO保留; ≈0.017 → 整模型只能CPU/MNN, NPU线仅限拆分实验模型。
            // ref=bRef 依据: A→B拆分与原模型CPU输出离线验证等价(cos=1.0), 故整模型可直接对B链基线比对。
            wPath = modelPath("rvc_whole.onnx")
            appendLine("[RVC] W(whole)=${File(wPath!!).length() / (1024 * 1024)} MB")
            benchRvc("RVC-WHOLE-F160", mapOf("backend" to "htp", "htp_performance_mode" to "burst", "fp16" to "0"), wPath!!, phone, lengths, pitch, sid, nsff0, null, bRef, 0.0)
            // round361 fp16 混杂变量假设 (0.0.126 探针规律): 崩坏运行全是 fp16=0
            // (WHOLE-F160=0.017 / ENGINE*(f16=0)=-0.038), 正确运行全是 fp16 默认开
            // (HTP-BST=0.99992 / CTX=0.99991)。补 WHOLE-F161 (fp16 默认) 直接定案:
            // cos≈0.999 → 整图在 HTP 本可正确, 崩坏是 fp32 路径之锅, 拆分结论需重审;
            // cos≈0.017 → 整图 NHWC 布局缺陷确认, 拆分双模块维持产品形态。
            benchRvc("RVC-WHOLE-F161", mapOf("backend" to "htp", "htp_performance_mode" to "burst"), wPath!!, phone, lengths, pitch, sid, nsff0, null, bRef, 0.0)
            // 0.0.37 GEN: 原模型 + ep.context_* → 编译并写出缓存 (期望 cold ≈65s, 文件落盘)
            val ctxPath = File(filesDir, "rvc_ctx.${com.example.kernelsustyleuikit.BuildConfig.VERSION_CODE}.onnx").absolutePath
            File(ctxPath).delete() // 探针每轮强制重生成; 文件名 rvc_前缀+当前versionCode后缀 → 版本升级自动清理
            val ctxCfg = mapOf(
                "ep.context_enable" to "1",
                "ep.context_file_path" to ctxPath,
                "ep.context_embed_mode" to "1",
            )
            benchRvc("RVC-CTX-GEN ", mapOf("backend" to "htp", "htp_performance_mode" to "burst"), bPath, phone, lengths, pitch, sid, nsff0, add4, bRef, aWarm, ctxCfg)
            val ctxFile = File(ctxPath)
            appendLine("[RVC] ctx file: exists=${ctxFile.exists()} size=${ctxFile.length() / (1024 * 1024)} MB ($ctxPath)")
            if (ctxFile.exists()) {
                // LOAD: 以缓存文件建 session → is_qnn_ctx_model (图内EPContext节点自动识别) → LoadQnnCtxFromOnnxGraph 跳过编译
                // 不能带 ep.context_*: 0.0.37实测 enable=1 且文件已存在 → ORT守卫0.25s即报
                // "Failed to generate EP context model since the file ... exists already", 该开关仅用于生成
                benchRvc("RVC-CTX-LOAD", mapOf("backend" to "htp", "htp_performance_mode" to "burst"), ctxPath, phone, lengths, pitch, sid, nsff0, add4, bRef, aWarm)
            } else {
                appendLine("[RVC-CTX-LOAD] SKIP: ctx 文件未生成")
            }
          } // judgeOnly: 研究矩阵段 (SIN-HTP/HTP-BST/WHOLE/CTX) 到此为止
            // ---- Plan-B 引擎E2E 共享合成输入 (cpu / htp 两个引擎测试同用) ----
            val srIn = 44100
            val engineInput = FloatArray(srIn * 2) { i ->
                val tt = i.toDouble() / srIn
                val env = (0.3 + 0.7 * kotlin.math.sin(2 * Math.PI * 0.5 * tt)).toFloat()
                (env * (0.4 * kotlin.math.sin(2 * Math.PI * 220.0 * tt) +
                    0.2 * kotlin.math.sin(2 * Math.PI * 440.0 * tt) +
                    0.1 * kotlin.math.sin(2 * Math.PI * 880.0 * tt))).toFloat()
            }
            if (!judgeOnly) {
            // ---- Plan-B 引擎E2E (假特征提取器): 重采样/滤波/f0/分块切片/推理/输出 全链路 ----
            // chunkT=64 强制多块 (300帧→5块, 含50帧上下文窗) 验证切片对齐; backend=cpu 不占HTP编译预算。
            // 输出时长必须 ≈输入2.0s —— 切片/去pad错误会直接体现在时长上。
            appendLine("--- ENGINE E2E: 2.0s@44100 → RvcEngine(rvc_whole, cpu, chunkT=64) ---")
            var cpuRef: FloatArray? = null // round361: HTP 各引擎段对 CPU 参照算 cos
            try {
                val engine = RvcEngine(FakeFeatureExtractor())
                val engineStart = System.nanoTime()
                val out = runBlocking {
                    engine.convert(
                        input = engineInput,
                        inputRate = srIn,
                        cfg = RvcEngine.Config(
                            modelPath = wPath!!,
                            backend = "cpu",
                            chunkT = 64,
                            outputSampleRate = 0,
                        ),
                    ) { stage -> appendLine("[ENGINE] stage: $stage") }
                }
                cpuRef = out.audio
                val elapsedMs = (System.nanoTime() - engineStart) / 1e6
                val outDur = out.audio.size.toDouble() / out.sampleRate
                var finite = true
                var peak = 0f
                for (v in out.audio) {
                    if (!v.isFinite()) {
                        finite = false
                        break
                    }
                    val a = abs(v)
                    if (a > peak) peak = a
                }
                val durDelta = outDur - 2.0
                val durOk = abs(durDelta) <= 0.15
                appendLine(
                    "[ENGINE] out=%.2fs @%dHz peak=%.3f finite=%b dur_ok=%b elapsed=%.1fs".format(
                        Locale.US, outDur, out.sampleRate, peak, finite, durOk, elapsedMs / 1000.0
                    )
                )
                if (!finite) appendLine("[ENGINE] WARN: 输出含 NaN/Inf")
                if (!durOk) appendLine("[ENGINE] WARN: 时长偏差 ${"%.3f".format(Locale.US, durDelta)}s (期望≈2.0s, 切片或去pad有误)")
            } catch (e: Throwable) {
                Log.e("Probe", "ENGINE failed", e)
                appendLine("[ENGINE] FAIL: ${e.message ?: e.javaClass.simpleName}")
            }

            // ---- 引擎级 HTP + context缓存: #1 现编译落盘(GEN), #2 应命中缓存(秒级) ----
            // 两次输出 cos≈1 验证缓存二进制与现编译等价; #2 stage 若仍是"编译"=缓存未命中。
            // 预算: GEN≈60s + #2≈5s (若缓存失效 #2 也60s → 尾部 GPU/QNNCPU 可能顶到360s超时, 但本段结果已先落盘)。
            // round361: fp16=0 → fp16=1 (0.0.126 探针规律: f16=0 全崩, f16 默认全对);
            // 并补 cos(HTP,CPU) — cos12 只证缓存等价, 证不了数值正确。
            appendLine("--- ENGINE-HTP: rvc_whole + 假特征, #1 GEN / #2 LOAD, fp16=1 ---")
            try {
                val engineH = RvcEngine(FakeFeatureExtractor())
                val htpCfg = RvcEngine.Config(
                    modelPath = wPath!!,
                    backend = "htp",
                    fp16 = "1", // round361: fp32 路径疑似 HTP 崩坏源, 改 fp16 默认档
                    chunkT = 256,
                )
                val t1 = System.nanoTime()
                val o1 = runBlocking { engineH.convert(engineInput, srIn, htpCfg) { s -> appendLine("[ENGINE-HTP] #1 $s") } }
                val ms1 = (System.nanoTime() - t1) / 1e6
                val t2 = System.nanoTime()
                val o2 = runBlocking { engineH.convert(engineInput, srIn, htpCfg) { s -> appendLine("[ENGINE-HTP] #2 $s") } }
                val ms2 = (System.nanoTime() - t2) / 1e6
                var dot = 0.0
                var na = 0.0
                var nb = 0.0
                val len = minOf(o1.audio.size, o2.audio.size)
                for (i in 0 until len) {
                    val a = o1.audio[i].toDouble()
                    val b = o2.audio[i].toDouble()
                    dot += a * b
                    na += a * a
                    nb += b * b
                }
                val cos = dot / (kotlin.math.sqrt(na) * kotlin.math.sqrt(nb) + 1e-12)
                // round361: 补 cos(HTP,CPU) — 整图引擎路径数值正确性直接判据
                val ref = cpuRef
                var cosHC = Double.NaN
                if (ref != null) {
                    var d2 = 0.0
                    var a2 = 0.0
                    var b2 = 0.0
                    val len2 = minOf(ref.size, o1.audio.size)
                    for (i in 0 until len2) {
                        val a = ref[i].toDouble()
                        val b = o1.audio[i].toDouble()
                        d2 += a * b
                        a2 += a * a
                        b2 += b * b
                    }
                    cosHC = d2 / (kotlin.math.sqrt(a2) * kotlin.math.sqrt(b2) + 1e-12)
                }
                val outDur = o1.audio.size.toDouble() / o1.sampleRate
                appendLine(
                    "[ENGINE-HTP] first=%.1fs(GEN) second=%.1fs(LOAD) cos12=%.6f cos(HTP,CPU)=%.6f out=%.2fs@%dHz dur_ok=%b".format(
                        Locale.US, ms1 / 1000.0, ms2 / 1000.0, cos, cosHC, outDur, o1.sampleRate, abs(outDur - 2.0) <= 0.15
                    )
                )
                if (cosHC < 0.99) appendLine("[ENGINE-HTP] WARN: HTP 整图引擎路径数值偏离 CPU (cos=$cosHC)")
                if (ms2 > ms1 * 0.5) appendLine("[ENGINE-HTP] WARN: #2 未明显快于 #1 → context缓存可能未命中 (核对#2 stage是否为'编译')")
                if (cos < 0.999) appendLine("[ENGINE-HTP] WARN: 两次输出 cos=$cos <0.999 → 缓存与现编译不一致")
            } catch (e: Throwable) {
                Log.e("Probe", "ENGINE-HTP failed", e)
                appendLine("[ENGINE-HTP] FAIL: ${e.message ?: e.javaClass.simpleName}")
            }

            } // judgeOnly: Plan-B E2E + ENGINE-HTP(ctx缓存) 到此为止
            // ---- ENGINE-HTP-SPLIT: 产品引擎路径×双模块 (round355, 目标收口件) ----
            // RvcEngine(Config(modelPath=core, sinModelPath=sin)) 全链 (特征/f0/链式/切片)
            // 在 HTP 上 vs CPU 参照 cos — 直接回答"RVC 在 HTP 上完整可运行"
            // (产品代码路径, 非探针裸跑; 双模块=两机实证正确且达标形态)
            appendLine("--- ENGINE-HTP-SPLIT: rvc_sin+rvc_core 走产品引擎路径 (CPU vs HTP) ---")
            try {
                val engineC = RvcEngine(FakeFeatureExtractor())
                val tc = System.nanoTime()
                val oC = runBlocking {
                    engineC.convert(
                        engineInput, srIn,
                        RvcEngine.Config(modelPath = bPath, sinModelPath = aPath, backend = "cpu", chunkT = 256, reportTiming = true),
                    ) { s -> appendLine("[ENGINE-SPLIT-CPU] $s") }
                }
                val msC = (System.nanoTime() - tc) / 1e6
                val splitCfg = RvcEngine.Config(
                    modelPath = bPath, sinModelPath = aPath, backend = "htp", fp16 = "1", chunkT = 256, reportTiming = true,
                )
                val engineN = RvcEngine(FakeFeatureExtractor())
                val tN = System.nanoTime()
                val oN = runBlocking {
                    engineN.convert(engineInput, srIn, splitCfg) { s -> appendLine("[ENGINE-SPLIT-HTP] #1 $s") }
                }
                val msN = (System.nanoTime() - tN) / 1e6
                val tN2 = System.nanoTime()
                val oN2 = runBlocking { engineN.convert(engineInput, srIn, splitCfg) { s -> appendLine("[ENGINE-SPLIT-HTP] #2 $s") } }
                val msN2 = (System.nanoTime() - tN2) / 1e6
                var dot = 0.0
                var na = 0.0
                var nb = 0.0
                val len = minOf(oC.audio.size, oN.audio.size)
                for (i in 0 until len) {
                    val a = oC.audio[i].toDouble()
                    val b = oN.audio[i].toDouble()
                    dot += a * b
                    na += a * a
                    nb += b * b
                }
                val cosHN = dot / (kotlin.math.sqrt(na) * kotlin.math.sqrt(nb) + 1e-12)
                val durN = oN.audio.size.toDouble() / oN.sampleRate
                val durOk = abs(durN - 2.0) <= 0.15
                appendLine(
                    "[ENGINE-SPLIT] cpu=%.1fs htp=%.1fs(GEN) htp2=%.1fs(LOAD) cos(HTP,CPU)=%.6f out=%.2fs@%dHz dur_ok=%b".format(
                        Locale.US, msC / 1000.0, msN / 1000.0, msN2 / 1000.0, cosHN, durN, oN.sampleRate, durOk,
                    )
                )
                if (cosHN < 0.99) appendLine("[ENGINE-SPLIT] WARN: HTP 产品路径数值偏离 CPU (cos=$cosHN)")
                if (!durOk) appendLine("[ENGINE-SPLIT] WARN: 时长偏差 ${"%.3f".format(Locale.US, durN - 2.0)}s")
                // 独立跑一次，避免把 ORT profiling 成本混进前面的 CPU/HTP 耗时。
                try {
                    val profileCfg = splitCfg.copy(reportTiming = false,
                        mainProfilePrefix = java.io.File(cacheDir, "rvc-providers").absolutePath)
                    runBlocking { engineN.convert(engineInput, srIn, profileCfg) { s ->
                        appendLine("[ENGINE-SPLIT-PROFILE] $s")
                    } }
                } catch (e: Exception) {
                    appendLine("[ENGINE-SPLIT-PROFILE] unavailable: ${e.javaClass.simpleName}")
                }
            } catch (e: Throwable) {
                Log.e("Probe", "ENGINE-SPLIT failed", e)
                appendLine("[ENGINE-SPLIT] FAIL: ${e.message ?: e.javaClass.simpleName}")
            }

            if (!judgeOnly) {
            // ---- ENGINE-SPLIT-LIVE: 实时逐跳延迟 (round356, 300ms 目标直接判据) ----
            // openLive 常驻会话 + N×convertWindow → 每跳计算耗时 avg/max;
            // 判据 = 单跳计算时间 <300ms (窗口时长是采样等待, 不计入计算延迟;
            // 调用方 LiveConverter 交叉淡入播放)。热身 2 跳后统计 10 跳。
            // round364-366: 窗口/跳改【产品对齐形态】1.0s窗(L35最小窗)/0.32s跳
            // (keepTail=32 帧 ≤ 35 帧步长 → 每跳恰1块) — 量到的即产品逐跳;
            // outLast=15360=32帧@48k。
            appendLine("--- ENGINE-SPLIT-LIVE: 逐跳延迟 (sin+core, htp, 12×1.0s窗/0.32s跳) ---")
            var liveHeld: RvcEngine.LiveSession? = null
            try {
                val engineV = RvcEngine(FakeFeatureExtractor())
                val liveCfg = RvcEngine.Config(modelPath = bPath, sinModelPath = aPath, backend = "htp", fp16 = "1")
                val lv = engineV.openLive(liveCfg) { s -> appendLine("[ENGINE-LIVE] $s") }
                liveHeld = lv
                val hops = ArrayList<Double>()
                var lastOutLen = 0
                // round369: 滚动窗按产品步进 0.32s (5120采样) — 与 LiveConverter 一致,
                // 特征缓存才有共享区可复用 (旧非重叠窗会让缓存恒 miss)
                val liveStream = FloatArray(16000 + 11 * 5120) { i ->
                    (0.4 * kotlin.math.sin(2 * Math.PI * (220.0 + 40.0 * kotlin.math.sin(i / 16000.0)) * i / 16000)).toFloat()
                }
                for (i in 0 until 12) {
                    val w = liveStream.copyOfRange(i * 5120, i * 5120 + 16000)
                    val th = System.nanoTime()
                    val ro = runBlocking { engineV.convertWindow(w, liveCfg, lv, keepTailFrames = 32) }
                    val ms = (System.nanoTime() - th) / 1e6
                    lastOutLen = ro.audio.size
                    if (i >= 2) hops.add(ms) // 前2跳热身
                }
                engineV.closeLive(lv)
                liveHeld = null
                val avg = hops.average()
                val mx = hops.max()
                val ok300 = avg < 300.0
                appendLine(
                    "[ENGINE-LIVE] hops=%d avg=%.1fms max=%.1fms outLast=%d 300ms达标=%b".format(
                        Locale.US, hops.size, avg, mx, lastOutLen, ok300,
                    )
                )
                appendLine("[ENGINE-LIVE] 注: 探针对=static256 整窗契约 (产品 L35 对=100帧/跳, 每跳恰1块 → 计算量×100/256; 真机产品数字以 App 内 HopStats 为准)")
                if (!ok300) appendLine("[ENGINE-LIVE] WARN: 逐跳均值 ${"%.1f".format(Locale.US, avg)}ms 超 300ms 目标")
            } catch (e: Throwable) {
                Log.e("Probe", "ENGINE-LIVE failed", e)
                appendLine("[ENGINE-LIVE] FAIL: ${e.message ?: e.javaClass.simpleName}")
                try { liveHeld?.let { engineCloseQuiet(it) } } catch (_: Throwable) {}
            }

            // ---- ENGINE-LIVE-REAL: 真实 contentvec 特征逐跳 (round357, 产品实时路径全真) ----
            // contentvec 不在旗标包内: adb push contentvec_v2.onnx /sdcard/ (或 filesDir) →
            // 本段用 Hubert 真特征跑逐跳; 无文件则 SKIP。假特征段测引擎, 本段测【全产品链】。
            appendLine("--- ENGINE-LIVE-REAL: 真特征逐跳 (contentvec + sin/core, htp) ---")
            val cvPath = sequenceOf(
                File(filesDir, "contentvec_v2.onnx"),
                File("/sdcard/contentvec_v2.onnx"),
                File(getExternalFilesDir(null) ?: filesDir, "contentvec_v2.onnx"),
            ).firstOrNull { it.isFile && it.length() > 1_000_000 }
            if (cvPath == null) {
                appendLine("[ENGINE-LIVE-REAL] SKIP: contentvec_v2.onnx 未推送 (adb push contentvec_v2.onnx /sdcard/)")
            } else {
                try {
                    val engineR = RvcEngine(
                        com.example.kernelsustyleuikit.engine.HubertOnnxFeatureExtractor(cvPath.absolutePath),
                    )
                    val liveCfgR = RvcEngine.Config(modelPath = bPath, sinModelPath = aPath, backend = "htp", fp16 = "1")
                    val lvR = engineR.openLive(liveCfgR) { s -> appendLine("[ENGINE-LIVE-REAL] $s") }
                    val hopsR = ArrayList<Double>()
                    // round369: 滚动窗按产品步进 0.32s (缓存共享区可复用)
                    val streamR = FloatArray(16000 + 7 * 5120) { i ->
                        (0.4 * kotlin.math.sin(2 * Math.PI * (220.0 + 40.0 * kotlin.math.sin(i / 16000.0)) * i / 16000)).toFloat()
                    }
                    for (i in 0 until 8) {
                        val w = streamR.copyOfRange(i * 5120, i * 5120 + 16000)
                        val th = System.nanoTime()
                        // round367: 末跳带 stage 回传 → 缓存复用/实喂采样入日志 (特征缓存证据行)
                        val onS: (String) -> Unit = if (i == 7) {
                            { s -> appendLine("[ENGINE-LIVE-REAL] hop$i: $s") }
                        } else {
                            {}
                        }
                        runBlocking { engineR.convertWindow(w, liveCfgR, lvR, keepTailFrames = 32, onStage = onS) }
                        val ms = (System.nanoTime() - th) / 1e6
                        if (i >= 2) hopsR.add(ms) // 前2跳热身
                    }
                    engineR.closeLive(lvR)
                    // 分相计时 (round359): contentvec 单独一拍 → 特征/合成占比参考
                    // round366: 窗长改 2.0s (1.0s 产品窗 + 双侧 0.5s 反射pad 后的实喂长度)
                    val extOnly = com.example.kernelsustyleuikit.engine.HubertOnnxFeatureExtractor(cvPath.absolutePath)
                    val wTest = FloatArray(32000) { j -> (0.4 * kotlin.math.sin(2 * Math.PI * 220.0 * j / 16000)).toFloat() }
                    val tF = System.nanoTime()
                    extOnly.extract(wTest)
                    val msF = (System.nanoTime() - tF) / 1e6
                    appendLine("[ENGINE-LIVE-REAL] contentvec 单拍: %.1fms/2.0s窗 (特征链占比参考)".format(Locale.US, msF))
                    val avg = hopsR.average()
                    val mx = hopsR.max()
                    appendLine(
                        "[ENGINE-LIVE-REAL] hops=%d avg=%.1fms max=%.1fms 300ms达标=%b".format(
                            Locale.US, hopsR.size, avg, mx, avg < 300.0,
                        )
                    )
                    if (avg >= 300.0) appendLine("[ENGINE-LIVE-REAL] WARN: 真特征逐跳均值 ${"%.1f".format(Locale.US, avg)}ms 超 300ms (contentvec 占比高则优化它)")
                } catch (e: Throwable) {
                    Log.e("Probe", "ENGINE-LIVE-REAL failed", e)
                    appendLine("[ENGINE-LIVE-REAL] FAIL: ${e.message ?: e.javaClass.simpleName}")
                }
            }

            // ---- ENGINE-LONG: 长音频路径真机验证 (分段特征 + 长f0 + 静态分块) + 堆水位 ----
            //100s >81.9s阈值 →特征走分段; HTP用上面 ENGINE-HTP 生成的缓存 (同fp16键) 不再编译;
            // heap 行同时给出 maxMemory — largeHeap 生效时应 >256MB。
            appendLine("--- ENGINE-LONG:100s 输入 → RvcEngine(htp缓存) ---")
            try {
                val srL = 16000
                val longInput = FloatArray(srL * 100) { i ->
                    val env = (0.3 + 0.7 * kotlin.math.sin(2 * Math.PI * 0.5 * i / srL)).toFloat()
                    (env * (0.4 * kotlin.math.sin(2 * Math.PI * 220.0 * i / srL))).toFloat()
                }
                val engineL = RvcEngine(FakeFeatureExtractor())
                val tL = System.nanoTime()
                val outL = runBlocking {
                    engineL.convert(
                        input = longInput,
                        inputRate = srL,
                        cfg = RvcEngine.Config(modelPath = wPath!!, backend = "htp", fp16 = "1"),
                    ) { s -> appendLine("[ENGINE-LONG] $s") }
                }
                val msL = (System.nanoTime() - tL) / 1e6
                val rt = Runtime.getRuntime()
                val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
                val maxMb = rt.maxMemory() / (1024 * 1024)
                val durL = outL.audio.size.toDouble() / outL.sampleRate
                appendLine(
                    "[ENGINE-LONG] dur=%.2fs@%dHz elapsed=%.1fs heap=%d/%dMB dur_ok=%b".format(
                        Locale.US, durL, outL.sampleRate, msL / 1000.0, usedMb, maxMb, abs(durL - 100.0) <= 0.3
                    )
                )
                if (abs(durL - 100.0) > 0.3) appendLine("[ENGINE-LONG] WARN: 时长偏离100s (分段特征/切片有误)")
                if (maxMb < 300) appendLine("[ENGINE-LONG] WARN: maxHeap=${maxMb}MB — largeHeap可能未生效")
            } catch (e: Throwable) {
                Log.e("Probe", "ENGINE-LONG failed", e)
                appendLine("[ENGINE-LONG] FAIL: ${e.message ?: e.javaClass.simpleName}")
            }

            } // judgeOnly: LIVE/LIVE-REAL/LONG 到此为止
            // ---- ENGINE-LIVE-PTH (round369): 真机【产品形态】逐跳定盘件 ----
            // 内置 shaoyu-xiaoqiu.pth (debug 旗标包 assets, round414) → 应用内 PthConverter
            // (assets pthkit.zip) → 产品 L35 拆分对 (100帧窗/35帧契约) → HTP 逐跳
            // (1.0s窗/0.32s跳/keepTail=32) + 缓存证据行。
            // 探针对是 static256 整窗契约, 每跳 256 帧计算量; 产品对每跳恰 100 帧
            // —— 本段才是产品逐跳的真机定盘数字。
            appendLine("--- ENGINE-LIVE-PTH: .pth → 应用内转换 → 产品 L35 对逐跳 (htp) ---")
            try {
                // round414: 判决对象内置 (用户指示: 和 rvc_whole.onnx 一样进 debug 内部, 不依赖 adb push)。
                // 推送的 *.pth 仅作非旗标包 (release) 的兜底; 内置存在时以内置为准 — 判决对象确定性。
                val bundled = runCatching {
                    if (assets.list("")?.contains("shaoyu-xiaoqiu.pth") == true) {
                        File(modelPath("shaoyu-xiaoqiu.pth"))
                    } else null
                }.getOrNull()?.takeIf { it.isFile && it.length() > 0L }
                val pth = bundled ?: sequenceOf(
                    // round413: MIUI 的 /sdcard/0/ 才是用户0真实存储根 (纯 /sdcard/ 会漏文件)
                    File("/sdcard/0/"),
                    File("/sdcard/"),
                    File("/storage/emulated/0/"),
                    filesDir,
                    getExternalFilesDir(null) ?: filesDir,
                ).flatMap { dir ->
                    dir.listFiles { f -> f.isFile && f.name.endsWith(".pth") }?.asSequence() ?: emptySequence()
                }.firstOrNull()
                if (pth == null) {
                    appendLine("[ENGINE-LIVE-PTH] SKIP: 未找到 .pth (内置 shaoyu-xiaoqiu.pth 缺失且无推送文件)")
                } else {
                    appendLine("[ENGINE-LIVE-PTH] 判决对象=${if (bundled != null) "内置 assets" else "外部文件"} ${pth.name} (${pth.length() / (1024 * 1024)}MB)")
                    val kit = com.example.kernelsustyleuikit.engine.pthkit.PthKitAsset.cached(this)
                    val outDir = File(filesDir, "pth_probe").also { it.deleteRecursively(); it.mkdirs() }
                    val outOnnx = File(outDir, "probe_conv.onnx")
                    val tC = System.nanoTime()
                    appendLine("[ENGINE-LIVE-PTH] 转换 ${pth.name} (${pth.length() / (1024 * 1024)}MB) → 应用内 PthConverter…")
                    val res = com.example.kernelsustyleuikit.engine.pthkit.PthConverter.convert(
                        pth, kit, outOnnx, threads = 4,
                    ) { s -> appendLine("[ENGINE-LIVE-PTH] $s") }
                    val msC = (System.nanoTime() - tC) / 1e6
                    val sinP = com.example.kernelsustyleuikit.engine.ModelValidator.pairedSinIfExists(res.file.absolutePath)
                    appendLine(
                        "[ENGINE-LIVE-PTH] 转换完成 %.1fs out=%s(%dMB) sin=%s sr=%d".format(
                            Locale.US, msC / 1000.0, res.file.name,
                            res.file.length() / (1024 * 1024), sinP?.let { File(it).name } ?: "无", res.sampleRate,
                        )
                    )
                    val engineP = RvcEngine(FakeFeatureExtractor())
                    val cfgP = RvcEngine.Config(
                        modelPath = res.file.absolutePath,
                        sinModelPath = sinP,
                        backend = "htp",
                        fp16 = "1",
                    )
                    if (judgeOnly && sinP != null) {
                        // Benchmark the imported L35 graph, not the older reference pair.
                        // Synthetic features isolate synthesis; these are not full real-audio timings.
                        val fileCfg = cfgP.copy(fp16 = "", reportTiming = true)
                        fun runFileArm(label: String, config: RvcEngine.Config) {
                            val wallStart = System.nanoTime()
                            val cpuStart = android.os.Process.getElapsedCpuTime()
                            try {
                                runBlocking { RvcEngine(FakeFeatureExtractor()).convert(engineInput, srIn, config) { s ->
                                    if (!s.startsWith("合成 (")) appendLine("[PTH-FILE-$label] $s")
                                } }
                                val wallMs = (System.nanoTime() - wallStart) / 1_000_000
                                val cpuMs = android.os.Process.getElapsedCpuTime() - cpuStart
                                appendLine("[PTH-FILE-$label] wall_ms=$wallMs process_cpu_ms=$cpuMs")
                            } catch (e: Exception) {
                                appendLine("[PTH-FILE-$label] FAIL: ${e.message ?: e.javaClass.simpleName}")
                            }
                        }
                        runFileArm("CPU", fileCfg.copy(backend = "cpu"))
                        runFileArm("HTP-FIRST", fileCfg)
                        runFileArm("HTP-REPEAT", fileCfg)
                        runFileArm("PROFILE", fileCfg.copy(reportTiming = false,
                            mainProfilePrefix = File(cacheDir, "pth-file-providers").absolutePath))
                    }
                    var lvP: RvcEngine.LiveSession? = null
                    try {
                        val lv = engineP.openLive(cfgP) { s -> appendLine("[ENGINE-LIVE-PTH] $s") }
                        lvP = lv
                        val hopsP = ArrayList<Double>()
                        val streamP = FloatArray(16000 + 7 * 5120) { i ->
                            (0.4 * kotlin.math.sin(2 * Math.PI * (220.0 + 40.0 * kotlin.math.sin(i / 16000.0)) * i / 16000)).toFloat()
                        }
                        var lastHopOut: FloatArray? = null
                        for (i in 0 until 8) {
                            val w = streamP.copyOfRange(i * 5120, i * 5120 + 16000)
                            val th = System.nanoTime()
                            val onS: (String) -> Unit = if (i == 7) {
                                { s -> appendLine("[ENGINE-LIVE-PTH] hop$i: $s") }
                            } else {
                                {}
                            }
                            val o = runBlocking {
                                engineP.convertWindow(w, cfgP, lv, keepTailFrames = 32, onStage = onS)
                            }
                            hopsP.add((System.nanoTime() - th) / 1e6)
                            if (!o.audio.all { it.isFinite() }) appendLine("[ENGINE-LIVE-PTH] WARN: hop$i 输出含 NaN/Inf")
                            if (i == 7) lastHopOut = o.audio
                        }
                        val stats = hopsP.drop(2) // 前2跳热身
                        val avg = stats.average()
                        val mx = stats.max()
                        val ok300 = avg < 300.0
                        appendLine(
                            "[ENGINE-LIVE-PTH] hops=%d avg=%.1fms max=%.1fms 300ms达标=%b (产品L35对, 每跳恰1块)".format(
                                Locale.US, stats.size, avg, mx, ok300,
                            )
                        )
                        if (!ok300) appendLine("[ENGINE-LIVE-PTH] WARN: 产品逐跳均值 ${"%.1f".format(Locale.US, avg)}ms 超 300ms")

                        // ---- 产品对数值判据 (round428 噪声公平口径): core 图 z 噪声
                        // (RandomNormalLike) 每跑重掷 — 单跑比单跑对噪声不公平 (cosNoise(HTP,HTP2)
                        // 只证 HTP 两次一致, 不是噪声水平)。双侧多跑取均值 (√n 压噪),
                        // 地板 = CPU 均值对半; 均值口径下系统偏移才显形。
                        val w7 = streamP.copyOfRange(7 * 5120, 7 * 5120 + 16000)
                        val ref = lastHopOut
                        if (ref != null) {
                            val cpuCfg = cfgP.copy(backend = "cpu")
                            val engineC = RvcEngine(FakeFeatureExtractor())
                            var lvC: RvcEngine.LiveSession? = null
                            try {
                                val lvc = engineC.openLive(cpuCfg) { s -> appendLine("[ENGINE-LIVE-PTH] $s") }
                                lvC = lvc
                                fun mean2(a: FloatArray, b: FloatArray): FloatArray {
                                    val n = minOf(a.size, b.size)
                                    return FloatArray(n) { (a[it] + b[it]) / 2f }
                                }
                                fun meanN(rs: List<FloatArray>): FloatArray {
                                    var acc = rs[0]
                                    for (i in 1 until rs.size) acc = mean2(acc, rs[i])
                                    return acc
                                }
                                val h1 = ref
                                val h2 = runBlocking { engineP.convertWindow(w7, cfgP, lv, keepTailFrames = 32) }.audio
                                val h3 = runBlocking { engineP.convertWindow(w7, cfgP, lv, keepTailFrames = 32) }.audio
                                val c1 = runBlocking { engineC.convertWindow(w7, cpuCfg, lvc, keepTailFrames = 32) }.audio
                                val c2 = runBlocking { engineC.convertWindow(w7, cpuCfg, lvc, keepTailFrames = 32) }.audio
                                val c3 = runBlocking { engineC.convertWindow(w7, cpuCfg, lvc, keepTailFrames = 32) }.audio
                                val c4 = runBlocking { engineC.convertWindow(w7, cpuCfg, lvc, keepTailFrames = 32) }.audio
                                val cosN = cosOf(h1, h2) // 兼容旧口径: HTP 两次一致
                                val floorAvg = cosOf(mean2(c1, c2), mean2(c3, c4))
                                val cosC = cosOf(meanN(listOf(h1, h2, h3)), meanN(listOf(c1, c2, c3, c4)))
                                // round430: 容差 0.002→0.01 — 3×4 均值口径下 0.005 量级差在
                                // 统计分辨率内 (0.0.188 真机: 0.9463 vs 地板 0.9510 差 0.0047,
                                // 同时 ISO 隔离已判 F32 core-on-HTP 贴地板正确) — 阈值过严会
                                // 把贴地板运行误判 false
                                val okNum = cosC >= floorAvg - 0.01
                                appendLine(
                                    "[ENGINE-LIVE-PTH] 数值 cos(HTP,CPU)=%.5f(均值3×4) cosNoise(HTP,HTP2)=%.5f CPU均值地板=%.5f 数值正确=%b".format(
                                        Locale.US, cosC, cosN, floorAvg, okNum,
                                    )
                                )
                                if (!okNum) {
                                    appendLine("[ENGINE-LIVE-PTH] WARN: 产品对 HTP 均值偏离 CPU 参照 (超出 CPU 均值地板)")
                                }
                            } finally {
                                lvC?.let { engineCloseQuiet(it) }
                            }
                        }
                    } finally {
                        lvP?.let { engineCloseQuiet(it) }
                    }

                    // ---- ENGINE-PTH-ISO (round426, 目标③ QDQ形态A/B + 同激励隔离): ----
                    // 产品 HTP 形态 = sin 恒 CPU + core 上 HTP (round374 定案), RandomNormalLike
                    // 在 sin 内 → sin 输出一次性捕获后【同一喂入】跑 core: CPU×2(地板) / HTP
                    // fp16=1(生产档) / HTP fp16=0 / QDQ 形态 — 直接回答三问:
                    // ①core 的 HTP 数值是否真坏 ②fp16 档位是否干系 ③QDQ 形态是否更对
                    appendLine("--- ENGINE-PTH-ISO: 同激励隔离 (sin恒CPU捕获, core CPU vs HTP×fp16/QDQ) ---")
                    try {
                        isoCore("F32", res.file.absolutePath, sinP)
                        val qdqOut = File(outDir, "probe_conv_qdq.onnx")
                        val qdq = runCatching {
                            val tQ = System.nanoTime()
                            com.example.kernelsustyleuikit.engine.pthkit.PthConverter.convert(
                                pth, kit, qdqOut, threads = 4, emitF32 = false,
                            ) { _ -> }.also {
                                appendLine(
                                    "[ENGINE-PTH-ISO][QDQ] 转换 %.1fs out=%s(%dMB)".format(
                                        Locale.US, (System.nanoTime() - tQ) / 1e9,
                                        it.file.name, it.file.length() / (1024 * 1024),
                                    )
                                )
                            }
                        }.onFailure {
                            appendLine("[ENGINE-PTH-ISO][QDQ] 转换 FAIL: ${it.message ?: it.javaClass.simpleName}")
                        }.getOrNull()
                        if (qdq != null) {
                            isoCore(
                                "QDQ", qdq.file.absolutePath,
                                com.example.kernelsustyleuikit.engine.ModelValidator.pairedSinIfExists(qdq.file.absolutePath),
                            )
                        }
                    } catch (e: Throwable) {
                        Log.e("Probe", "ENGINE-PTH-ISO failed", e)
                        appendLine("[ENGINE-PTH-ISO] FAIL: ${e.message ?: e.javaClass.simpleName}")
                    }
                }
            } catch (e: Throwable) {
                Log.e("Probe", "ENGINE-LIVE-PTH failed", e)
                appendLine("[ENGINE-LIVE-PTH] FAIL: ${e.message ?: e.javaClass.simpleName}")
            }
            benchRvc("RVC-GPU    ", mapOf("backend" to "gpu"), bPath, phone, lengths, pitch, sid, nsff0, add4, bRef, aWarm)
            benchRvc("RVC-QNNCPU ", mapOf("backend" to "cpu"), bPath, phone, lengths, pitch, sid, nsff0, add4, bRef, aWarm)
        } else {
            appendLine("[RVC-QNN ] SKIP: QNN 未就绪")
        }
    }

    /** 输出顺序 (split_rvc.py): 单输出 audio */
    private val rvcOutNames = listOf("audio")

    /** A 模型: nsff0 -> Add_4 激励 (只在 CPU 跑), 返回 (add4, [cold, warm]ms) */
    /** 异常路径兜底关实时会话 (round356) */
    private fun engineCloseQuiet(live: RvcEngine.LiveSession) {
        try {
            RvcEngine(null).closeLive(live)
        } catch (_: Throwable) {}
    }

    /** 波形 cos 相似度 (round381: 随机激励产物的噪声地板口径判据用) */
    private fun cosOf(a: FloatArray, b: FloatArray): Double {
        val n = minOf(a.size, b.size)
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in 0 until n) {
            val x = a[i].toDouble()
            val y = b[i].toDouble()
            dot += x * y
            na += x * x
            nb += y * y
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb) + 1e-12)
    }

    private fun runSineA(aPath: String, nsff0: FloatArray): Pair<FloatArray, DoubleArray>? {
        var opts: OrtSession.SessionOptions? = null
        var session: OrtSession? = null
        return try {
            val env = OrtEnvironment.getEnvironment()
            val o = OrtSession.SessionOptions()
            opts = o
            val tc = System.nanoTime()
            val s = env.createSession(aPath, o)
            session = s
            val out1 = runSineOnce(env, s, nsff0)
            val cold = (System.nanoTime() - tc) / 1e6
            val tw = System.nanoTime()
            runSineOnce(env, s, nsff0)
            val warm = (System.nanoTime() - tw) / 1e6
            appendLine("[RVC-A  ] sine CPU : cold %8.1f | warm %8.1f ms".format(Locale.US, cold, warm))
            Pair(out1, doubleArrayOf(cold, warm))
        } catch (e: Throwable) {
            Log.e("Probe", "RVC-A failed", e)
            appendLine("[RVC-A  ] FAIL: %s".format(Locale.US, e.message ?: e.javaClass.simpleName))
            null
        } finally {
            try { session?.close() } catch (_: Throwable) {}
            try { opts?.close() } catch (_: Throwable) {}
        }
    }

    private fun runSineOnce(env: OrtEnvironment, session: OrtSession, nsff0: FloatArray): FloatArray {
        val tF0 = fTensor(env, nsff0, longArrayOf(1, 256))
        try {
            session.run(mapOf("nsff0" to tF0)).use { res ->
                return flattenFloat(res[0].value)
            }
        } finally {
            tF0.close()
        }
    }

    /**
     * [SIN-HTP] (round374 定案件): 正弦激励子图 l_sin_gen 的 HTP 数值 A/B —
     * 同一 nsff0 输入, sin-on-HTP vs sin-on-CPU 的 cos。0.0.136 探针判读依据:
     * 直跑 sin-CPU+core-HTP cos=0.99992 ✓ / 引擎 sin-HTP 链 -0.0384 ❌ /
     * 整图内置 l_sin_gen 0.017 ❌ / F160≈F161 = fp16 无关。cos≈0 → 子图崩坏坐实,
     * 产品形态 = 拆分对 + sin 恒 CPU (引擎已定案) 即可收口。
     */
    private fun benchSineHtp(aPath: String, cpuOut: FloatArray, nsff0: FloatArray) {
        var opts: OrtSession.SessionOptions? = null
        var session: OrtSession? = null
        try {
            val env = OrtEnvironment.getEnvironment()
            val o = OrtSession.SessionOptions()
            opts = o
            o.addExecutionProvider(
                qnnDevices,
                buildEpOpts(mapOf("backend" to "htp", "htp_performance_mode" to "burst")),
            )
            val tc = System.nanoTime()
            val s = env.createSession(aPath, o)
            session = s
            runSineOnce(env, s, nsff0) // 首跑(含 NPU 编译)
            val cold = (System.nanoTime() - tc) / 1e6
            val tw = System.nanoTime()
            val h = runSineOnce(env, s, nsff0) // 热跑
            val warm = (System.nanoTime() - tw) / 1e6
            val n = minOf(cpuOut.size, h.size)
            var dot = 0.0
            var na = 0.0
            var nb = 0.0
            var md = 0f
            for (i in 0 until n) {
                val a = cpuOut[i].toDouble()
                val b = h[i].toDouble()
                dot += a * b
                na += a * a
                nb += b * b
                val d = abs(a - b).toFloat()
                if (d > md) md = d
            }
            val cos = dot / (Math.sqrt(na) * Math.sqrt(nb) + 1e-12)
            appendLine(
                "[SIN-HTP] cold %8.1f | warm %8.1f | cos(HTP,CPU)=%.5f maxDiff=%.2e".format(
                    Locale.US, cold, warm, cos, md,
                )
            )
            if (cos < 0.99) {
                appendLine("[SIN-HTP] WARN: 正弦激励子图在 HTP 数值崩坏 (l_sin_gen 算子集) — 产品形态=拆分+sin恒CPU")
            }
        } catch (e: Throwable) {
            Log.e("Probe", "SIN-HTP failed", e)
            appendLine("[SIN-HTP] FAIL: %s".format(Locale.US, e.message ?: e.javaClass.simpleName))
        } finally {
            try { session?.close() } catch (_: Throwable) {}
            try { opts?.close() } catch (_: Throwable) {}
        }
    }

    /**
     * ENGINE-PTH-ISO v2 (round428): 同激励隔离 + 噪声公平口径。
     * 取证: core 图内自带未播种 RandomNormalLike (z 噪声, /enc_p/Split→Mul) —
     * v1 假喂入下输出被 z 噪声支配 (CPU 自比地板仅 0.56, PC 复现 0.5658), 全部判决被噪声
     * 淹没; 且 cosNoise(HTP,HTP2) 测的是"HTP 两次一致"而非法噪水平 (CPU 侧噪声每跑重掷)。
     * v2: ①信号占优喂入 (FakeFeatureExtractor 同配方特征 + 平滑正弦 f0) ②每档 6 跑取均值
     * (零均值噪声 √6 压制) ③双侧同口径 — cos(ref均值, 臂均值) 才是系统偏移的公平判读;
     * 单跑地板/均值地板同报, 供判读残余。
     */
    private fun isoCore(form: String, corePath: String, sinPath: String?) {
        if (sinPath == null || !File(sinPath).isFile) {
            appendLine("[ENGINE-PTH-ISO][$form] SKIP: 无配对 sin")
            return
        }
        val env = OrtEnvironment.getEnvironment()
        val known = setOf("phone", "phone_lengths", "pitch", "sid", "nsff0", "pitchf", "phase0")
        val closables = ArrayList<AutoCloseable>()
        try {
            val sin = env.createSession(sinPath)
            val coreCpu = env.createSession(corePath)
            closables.add(sin)
            closables.add(coreCpu)

            val t = (coreCpu.inputInfo["pitch"]?.info as? ai.onnxruntime.TensorInfo)
                ?.shape?.getOrNull(1)?.toInt()?.takeIf { it > 0 } ?: 100
            val boundary = coreCpu.inputNames.filter { it !in known }

            // 信号占优喂入 (与 live 臂同配方): 50Hz 伪特征 ×2 → 100Hz; 平滑正弦扫频 f0 →
            // pitch=mel 量化 (F0Extractor.melCoarse 同式)
            val feats50 = FakeFeatureExtractor().extract(FloatArray(16000))
            val phone = FloatArray(t * 768) { i -> feats50[(i / 768) / 2][i % 768] }
            val nsff0 = FloatArray(t) { j -> (220.0 + 40.0 * kotlin.math.sin(j * 5120.0 / 16000.0)).toFloat() }
            val pitch = IntArray(t) { j -> F0Extractor.melCoarse(nsff0[j]) }

            val sinIn = sin.inputNames.first { it != "phase0" }
            val sinFeeds = LinkedHashMap<String, OnnxTensor>()
            sinFeeds[sinIn] = fTensor(env, nsff0, longArrayOf(1, t.toLong()))
            if ("phase0" in sin.inputNames.toSet()) {
                sinFeeds["phase0"] = fTensor(env, floatArrayOf(0f), longArrayOf(1))
            }
            val sinRes = sin.run(sinFeeds) // sin 恒 CPU 捕获一次 → 同喂 (其内随机源出局)
            closables.add(sinRes)
            val outNames = sin.outputNames.toList()
            for (b in boundary) {
                if (outNames.indexOf(b) < 0) throw IllegalStateException("sin 缺切割张量 $b")
            }

            fun coreRun(core: OrtSession): FloatArray {
                val feeds = LinkedHashMap<String, OnnxTensor>()
                try {
                    feeds["phone"] = fTensor(env, phone, longArrayOf(1, t.toLong(), 768))
                    val names = core.inputNames.toSet()
                    if ("phone_lengths" in names) {
                        val is32 = (core.inputInfo["phone_lengths"]?.info as? ai.onnxruntime.TensorInfo)?.type ==
                            ai.onnxruntime.OnnxJavaType.INT32
                        feeds["phone_lengths"] = if (is32) {
                            iTensor(env, intArrayOf(t), longArrayOf(1))
                        } else {
                            lTensor(env, longArrayOf(t.toLong()), longArrayOf(1))
                        }
                    }
                    val isPitch32 = (core.inputInfo["pitch"]?.info as? ai.onnxruntime.TensorInfo)?.type ==
                        ai.onnxruntime.OnnxJavaType.INT32
                    feeds["pitch"] = if (isPitch32) {
                        iTensor(env, pitch, longArrayOf(1, t.toLong()))
                    } else {
                        lTensor(env, pitch.map { it.toLong() }.toLongArray(), longArrayOf(1, t.toLong()))
                    }
                    if ("sid" in names) {
                        val is32 = (core.inputInfo["sid"]?.info as? ai.onnxruntime.TensorInfo)?.type ==
                            ai.onnxruntime.OnnxJavaType.INT32
                        feeds["sid"] = if (is32) {
                            iTensor(env, intArrayOf(0), longArrayOf(1))
                        } else {
                            lTensor(env, longArrayOf(0L), longArrayOf(1))
                        }
                    }
                    for (b in boundary) feeds[b] = sinRes[outNames.indexOf(b)] as OnnxTensor
                    core.run(feeds).use { res -> return flattenFloat(res[0].value) }
                } finally {
                    boundary.forEach { feeds.remove(it) }
                    feeds.values.forEach { it.close() }
                }
            }

            // K 跑取均值 (z 噪声零均值 → √K 压制); 单跑地板/均值地板同报
            val k = 6
            fun avgRuns(core: OrtSession): Array<FloatArray> = Array(k) { coreRun(core) }
            fun meanOf(rs: Array<FloatArray>, from: Int, to: Int): FloatArray {
                val out = FloatArray(rs[from].size)
                for (i in from until to) {
                    val r = rs[i]
                    for (j in out.indices) out[j] += r[j] / (to - from).toFloat()
                }
                return out
            }

            val cpuRuns = avgRuns(coreCpu)
            val ref = meanOf(cpuRuns, 0, k)
            val floorSingle = cosOf(cpuRuns[0], cpuRuns[1])
            val floorAvg = cosOf(meanOf(cpuRuns, 0, k / 2), meanOf(cpuRuns, k / 2, k))
            appendLine(
                "[ENGINE-PTH-ISO][$form] frames=$t 切割张量=${boundary.size} " +
                    "z噪声在core图内→信号喂入+${k}跑均值; 单跑地板=%.6f 均值地板=%.6f".format(
                        Locale.US, floorSingle, floorAvg,
                    )
            )

            fun runArm(tag: String, epOpts: Map<String, String>) {
                var opts: OrtSession.SessionOptions? = null
                var core: OrtSession? = null
                try {
                    opts = OrtSession.SessionOptions()
                    opts.addExecutionProvider(qnnDevices, buildEpOpts(epOpts))
                    core = env.createSession(corePath, opts)
                    coreRun(core) // 首跑含 HTP 编译
                    val tw = System.nanoTime()
                    val runs = avgRuns(core)
                    val warm = (System.nanoTime() - tw) / 1e6 / k
                    val out = meanOf(runs, 0, k)
                    val cAvg = cosOf(ref, out)
                    val cSingle = cosOf(ref, runs[0])
                    var acc = 0.0
                    val n = minOf(ref.size, out.size)
                    for (i in 0 until n) {
                        val d = (ref[i] - out[i]).toDouble()
                        acc += d * d
                    }
                    val rms = kotlin.math.sqrt(acc / n).toFloat()
                    val ok = cAvg >= floorAvg - 0.002
                    appendLine(
                        "[ENGINE-PTH-ISO][$form][$tag] cos(HTP,CPU)均值=%.6f 单跑=%.6f rmsDiff=%.2e warm=%.1fms ISO判定=%b".format(
                            Locale.US, cAvg, cSingle, rms, warm, ok,
                        )
                    )
                    if (!ok) appendLine("[ENGINE-PTH-ISO][$form][$tag] WARN: core-on-HTP 均值偏离 CPU 参照 (超出均值地板)")
                } catch (e: Throwable) {
                    Log.e("Probe", "ISO $form $tag failed", e)
                    appendLine("[ENGINE-PTH-ISO][$form][$tag] FAIL: ${e.message ?: e.javaClass.simpleName}")
                } finally {
                    try { core?.close() } catch (_: Throwable) {}
                    try { opts?.close() } catch (_: Throwable) {}
                }
            }

            runArm("HTP-F161", mapOf("backend" to "htp", "htp_performance_mode" to "burst", "fp16" to "1"))
            runArm("HTP-F160", mapOf("backend" to "htp", "htp_performance_mode" to "burst", "fp16" to "0"))
        } catch (e: Throwable) {
            Log.e("Probe", "ISO $form failed", e)
            appendLine("[ENGINE-PTH-ISO][$form] FAIL: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            for (d in closables) {
                try {
                    d.close()
                } catch (_: Throwable) {
                }
            }
        }
    }

    /**
     * 通用 bench。add4 非空 = B 模型(喂 add4); add4 == null = WHOLE 整模型(喂 nsff0)。
     * ref==null 时打印输出名(CPU 基线)。
     */
    private fun benchRvc(
        label: String,
        qnnOpts: Map<String, String>?,
        modelPath: String,
        phone: FloatArray,
        lengths: IntArray,
        pitch: IntArray,
        sid: IntArray,
        nsff0: FloatArray,
        add4: FloatArray?,
        ref: List<FloatArray>?,
        aWarmMs: Double,
        sessionCfg: Map<String, String>? = null, // session 级配置 (ep.context_* 走 addConfigEntry, 不是 EP opts)
    ): List<FloatArray>? {
        var opts: OrtSession.SessionOptions? = null
        var session: OrtSession? = null
        return try {
            val env = OrtEnvironment.getEnvironment()
            val o = OrtSession.SessionOptions()
            opts = o
            try {
                // verbose: 让 QNN EP 打印算子分区/回退诊断 (logcat: onnxruntime/QNN)
                o.setSessionLogLevel(ai.onnxruntime.OrtLoggingLevel.ORT_LOGGING_LEVEL_VERBOSE)
            } catch (_: Throwable) {}
            sessionCfg?.forEach { (k, v) -> o.addConfigEntry(k, v) }
            if (qnnOpts != null) {
                // 官方键名是 backend_type (旧键 "backend" 会被静默忽略 → 全走默认 HTP)
                o.addExecutionProvider(qnnDevices, buildEpOpts(qnnOpts))
            }

            val tc = System.nanoTime()
            val s = env.createSession(modelPath, o)
            session = s
            if (ref == null) appendLine("[RVC] outputs: ${s.outputNames}") // CPU 基线打印输出顺序
            val out1 = runCore(env, s, phone, lengths, pitch, sid, nsff0, add4) // 首跑(含惰性初始化)
            val cold = (System.nanoTime() - tc) / 1e6
            val tw = System.nanoTime()
            runCore(env, s, phone, lengths, pitch, sid, nsff0, add4) // 热跑(稳态)
            val warm = (System.nanoTime() - tw) / 1e6

            // pipe = A(warm) + B(warm): 生产管线总耗时 (500ms 目标口径)
            appendLine("[%s] cold %8.1f | warm %8.1f | pipe %8.1f ms"
                .format(Locale.US, label, cold, warm, aWarmMs + warm))
            // 逐输出对比
            ref?.let { refs ->
                for (i in refs.indices) {
                    val r = refs[i]
                    val b = out1.getOrNull(i) ?: break
                    if (r.size != b.size) {
                        appendLine("    [?$i] size mismatch ${r.size} vs ${b.size}")
                        continue
                    }
                    val dot = r.zip(b).sumOf { (a, c) -> (a.toDouble() * c) }
                    val nr = Math.sqrt(r.sumOf { it.toDouble() * it })
                    val nh = Math.sqrt(b.sumOf { it.toDouble() * it })
                    val cos = dot / (nr * nh + 1e-12)
                    val md = r.zip(b).maxOf { (a, c) -> abs(a - c) }
                    val name = rvcOutNames.getOrElse(i) { "o$i" }
                    appendLine("    %-5s cos=%.5f maxDiff=%.2e".format(Locale.US, name, cos, md))
                }
            }
            out1
        } catch (e: Throwable) {
            Log.e("Probe", "$label failed", e)
            appendLine("[%s] FAIL: %s".format(Locale.US, label, e.message ?: e.javaClass.simpleName))
            null
        } finally {
            try { session?.close() } catch (_: Throwable) {}
            try { opts?.close() } catch (_: Throwable) {}
        }
    }

    /** 任意层级 float 数组递归展平 */
    private fun flattenFloat(v: Any?): FloatArray = when (v) {
        is FloatArray -> v
        is IntArray -> FloatArray(v.size) { v[it].toFloat() }
        is LongArray -> FloatArray(v.size) { v[it].toFloat() }
        is DoubleArray -> FloatArray(v.size) { v[it].toFloat() }
        is Array<*> -> {
            var total = 0
            for (x in v) total += flattenFloat(x).size
            val out = FloatArray(total)
            var k = 0
            for (x in v) {
                val f = flattenFloat(x)
                f.copyInto(out, k)
                k += f.size
            }
            out
        }
        else -> FloatArray(0)
    }

    /** B 模型推理: phone/phone_lengths/pitch/sid + A 产出的 add4 -> [audio, flow] */
    /** 推理: add4 非空 = B 模型(4输入+add4); add4 == null = WHOLE 整模型(5输入含 nsff0) */
    private fun runCore(
        env: OrtEnvironment,
        session: OrtSession,
        phone: FloatArray,
        lengths: IntArray,
        pitch: IntArray,
        sid: IntArray,
        nsff0: FloatArray,
        add4: FloatArray?,
    ): List<FloatArray> {
        val tPhone = fTensor(env, phone, longArrayOf(1, 256, 768))
        val tLen = iTensor(env, lengths, longArrayOf(1))
        val tPitch = iTensor(env, pitch, longArrayOf(1, 256))
        val tSid = iTensor(env, sid, longArrayOf(1))
        val tAdd4 = add4?.let { fTensor(env, it, longArrayOf(1, 122880, 1)) }
        val tF0 = if (add4 == null) fTensor(env, nsff0, longArrayOf(1, 256)) else null
        try {
            val feeds = mutableMapOf<String, OnnxTensor>(
                "phone" to tPhone,
                "phone_lengths" to tLen,
                "pitch" to tPitch,
                "sid" to tSid,
            )
            if (tAdd4 != null) feeds["/dec/m_source/l_sin_gen/Add_4_output_0"] = tAdd4
            if (tF0 != null) feeds["nsff0"] = tF0
            session.run(feeds).use { res ->
                val n = res.size()
                val outs = ArrayList<FloatArray>(n)
                for (i in 0 until n) outs.add(flattenFloat(res[i].value))
                return outs
            }
        } finally {
            tPhone.close(); tLen.close(); tPitch.close(); tSid.close()
            tAdd4?.close(); tF0?.close()
        }
    }
}

/**
 * 探针专用假特征提取器: 50Hz 帧 × 768 维确定性伪随机。
 * 只验证引擎机械链路 (形状/分块/时长/数值有限), 不代表真实变声质量。
 */
private class FakeFeatureExtractor : FeatureExtractor {
    override fun extract(pcm16k: FloatArray): Array<FloatArray> {
        val frames = pcm16k.size / 320 // hubert 50Hz (320 采样/帧@16k)
        return Array(frames) { i ->
            FloatArray(768) { d -> (((i * 31 + d * 17) % 100) - 50) / 250f }
        }
    }
}
