package com.example.kernelsustyleuikit.ui.viewmodel

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.example.kernelsustyleuikit.TemplateApplication
import com.example.kernelsustyleuikit.engine.Pcm
import com.example.kernelsustyleuikit.engine.WavIo
import com.example.kernelsustyleuikit.ui.screen.convert.ConvertUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/**
 * ConvertViewModel 编排测试 (Robolectric): 前置校验 / 选输入 / 端到端转换 /
 * HTP→CPU 降级 (JVM 无 QNN → 默认 htp 设置下必须降级才可能成功) / 取消 no-op。
 * sdk=33:避开 TemplateApplication 在 API34+ 的 HiddenApiBypass 路径 (JVM 不可用)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TemplateApplication::class)
class ConvertViewModelTest {

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    private suspend fun await(vm: ConvertViewModel, what: String, cond: (ConvertUiState) -> Boolean) {
        val deadline = System.currentTimeMillis() + 60_000
        while (System.currentTimeMillis() < deadline) {
            idle()
            if (cond(vm.uiState.value)) return
            delay(50)
        }
        throw AssertionError("等待超时($what): ${vm.uiState.value}")
    }

    @Test
    fun convertWithoutInputFailsFast() = runBlocking {
        val vm = ConvertViewModel()
        idle()
        vm.convert()
        // 输入检查已移入协程 (inputPcm释放后走缓存重解码路径) → 需等待状态落地
        await(vm, "无输入报错") { !it.running && it.message != null }
        val s = vm.uiState.value
        assertFalse(s.running)
        assertTrue("message=${s.message}", s.message?.contains("输入音频") == true)
    }

    @Test
    fun cancelConvertWhenIdleIsNoOp() {
        val vm = ConvertViewModel()
        idle()
        vm.cancelConvert()
        idle()
        assertFalse(vm.uiState.value.running)
        assertNull("空闲取消不应写消息: ${vm.uiState.value.message}", vm.uiState.value.message)
    }

    /** 种子: 模型索引 + 内容模型 + 输入wav → (modelDst, contentDst, wav); 缺文件时 Assume 跳过 */
    private fun seedFlow(): Triple<File, File, File> {
        val app = ApplicationProvider.getApplicationContext<TemplateApplication>()
        val modelSrc = sequenceOf(
            File("src/experimentalAssets/rvc_whole.onnx"),
            File("C:/Users/Administrator/Desktop/Ty_RVC/app/src/experimentalAssets/rvc_whole.onnx"),
            File("src/main/assets/rvc_whole.onnx"),
            File("C:/Users/Administrator/Desktop/Ty_RVC/app/src/main/assets/rvc_whole.onnx"),
        ).firstOrNull { it.exists() }
        assumeTrue("rvc_whole.onnx missing", modelSrc != null)
        val contentSrc = sequenceOf(
            File("D:/DSH_work/contentvec_fp16_fixture.onnx"),
            File("src/experimentalAssets/contentvec_fp16_fixture.onnx"),
        ).firstOrNull { it.exists() }
        assumeTrue("contentvec fixture missing", contentSrc != null)

        val modelDst = File(app.filesDir, "vmtest_rvc.onnx")
        modelSrc!!.copyTo(modelDst, overwrite = true)
        val contentDst = File(app.filesDir, "vmtest_content.onnx")
        contentSrc!!.copyTo(contentDst, overwrite = true)

        val wav = File(app.cacheDir, "vmtest_in.wav")
        WavIo.write(
            wav.absolutePath,
            Pcm(FloatArray(16000) { (0.3 * sin(2.0 * PI * 220.0 * it / 16000)).toFloat() }, 16000),
        )

        app.getSharedPreferences("models", Context.MODE_PRIVATE).edit {
            putString(
                "index",
                JSONArray().put(
                    JSONObject().apply {
                        put("id", "vmtest_rvc")
                        put("name", "VM测试模型")
                        put("path", modelDst.absolutePath)
                        put("size", modelDst.length())
                        put("at", 1)
                        put("inputs", JSONArray(listOf("phone", "phone_lengths", "pitch", "sid", "nsff0")))
                        put("outputs", JSONArray(listOf("audio")))
                        put("sr", 48000)
                    }
                ).toString(),
            )
            putString("selected_id", "vmtest_rvc")
            putString("content_model", contentDst.absolutePath)
        }
        // 推理设置也显式种默认: ConvertViewModel里的 settings 是文件级单例(lazy prefs) —
        // 首次触碰的测试会把它钉在自己的prefs上, 后续测试读到的是陈旧值 → 顺序相关假绿风险。
        // 每个用 seedFlow 的测试都自备确定设置, 与测试执行顺序无关。
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit {
            putInt("infer_chunk_t", 256)
            putString("infer_backend", "htp")
            putString("infer_fp16", "")
            putBoolean("infer_burst", true)
            putInt("infer_out_sr", 0)
        }
        return Triple(modelDst, contentDst, wav)
    }

    @Test
    fun fullFlowWithHtpFallbackProducesPlayableResult() = runBlocking<Unit> {
        val (modelDst, contentDst, wav) = seedFlow()
        // 前置证明: seedFlow种的是htp → JVM无QNN → EngineException → ConvertVM降级CPU
        // (round138隔离修复后此前提与测试顺序无关, 降级路径成为确定性执行)
        val backendAtStart = com.example.kernelsustyleuikit.templateApp
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .getString("infer_backend", "?")
        assertEquals("fullFlow前提: backend应为htp(才走降级)", "htp", backendAtStart)

        val vm = ConvertViewModel()
        idle()

        // 1) 选输入 (file:// URI → ContentResolver 直读)
        vm.pickInput(Uri.fromFile(wav))
        await(vm, "输入解码") { it.inputInfo != null }

        // 2) 转换 — 默认设置 backend=htp; JVM 无 QNN → 必须经 HTP→CPU 降级才可能成功
        vm.convert()
        await(vm, "转换完成") { !it.running && it.message != null }

        val s = vm.uiState.value
        assertTrue("message=${s.message}", s.message?.contains("转换完成") == true)
        assertTrue("canPlay=${s.canPlay}", s.canPlay)
        val out = s.resultPath?.let { File(it) }
        assertNotNull("结果路径应存在", out)
        assertTrue("结果文件应存在", out!!.exists() && out.length() > 1000)

        // 3) 释放输入后的二次转换: inputPcm 已置 null → 走缓存文件重解码路径
        vm.convert()
        await(vm, "二次转换启动") { it.running }
        await(vm, "二次转换结束") { !it.running }
        assertTrue("二次转换应成功: ${vm.uiState.value.message}", vm.uiState.value.message?.contains("转换完成") == true)

        // 4) 完成后再取消 = no-op (不覆盖成功状态)
        vm.cancelConvert()
        idle()
        assertTrue("取消不应改写成功状态", vm.uiState.value.message?.contains("转换完成") == true)

        // 清理
        modelDst.delete()
        contentDst.delete()
        wav.delete()
        out.delete()
    }

    /**
     * 设置→引擎全链生效: infer_out_sr=44100 (≠模型原生48000, 默认路径也是48000 →
     * 只有设置真的传进引擎才会出44100) — 证明"速度-质量设置"不是摆设。
     * backend=cpu 顺带免去 HTP 降级等待。
     */
    @Test
    fun nonDefaultSettingsReachEngine() = runBlocking<Unit> {
        val (modelDst, contentDst, wav) = seedFlow()
        val app = ApplicationProvider.getApplicationContext<TemplateApplication>()
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit {
            putInt("infer_chunk_t", 512)
            putString("infer_backend", "cpu")
            putString("infer_fp16", "1")
            putBoolean("infer_burst", false)
            putInt("infer_out_sr", 44100)
        }

        val vm = ConvertViewModel()
        idle()
        vm.pickInput(Uri.fromFile(wav))
        await(vm, "输入解码") { it.inputInfo != null }
        vm.convert()
        await(vm, "转换完成") { !it.running && it.message != null }

        val s = vm.uiState.value
        assertTrue("msg=${s.message}", s.message?.contains("转换完成") == true)
        assertTrue("消息应含44100: ${s.message}", s.message?.contains("44100") == true)
        val out = s.resultPath?.let { File(it) }
        assertNotNull("结果路径应存在", out)
        assertEquals("结果文件头应为44100Hz", 44100, WavIo.read(out!!.absolutePath).sampleRate)

        // 还原默认设置: settings是文件级单例(lazy) — 本测试写的44100会钉在单例持有的同一
        // prefs实例上, 不还原则后续测试(如fullFlow的htp降级路径)读到污染值 → 顺序相关假绿
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit {
            putInt("infer_chunk_t", 256)
            putString("infer_backend", "htp")
            putString("infer_fp16", "")
            putBoolean("infer_burst", true)
            putInt("infer_out_sr", 0)
        }

        modelDst.delete()
        contentDst.delete()
        wav.delete()
        out.delete()
    }

    /** 内容模型导入成功路径: Convert 页按钮 → VM.importContent → contentReady=true */
    @Test
    fun importContentViaConvertVmSetsReady() = runBlocking<Unit> {
        val app = ApplicationProvider.getApplicationContext<TemplateApplication>()
        val contentSrc = sequenceOf(
            File("D:/DSH_work/contentvec_fp16_fixture.onnx"),
            File("src/experimentalAssets/contentvec_fp16_fixture.onnx"),
        ).firstOrNull { it.exists() }
        assumeTrue("contentvec fixture missing", contentSrc != null)
        val f = File(app.cacheDir, "vmtest_content_via_vm.onnx")
        contentSrc!!.copyTo(f, overwrite = true)

        val vm = ConvertViewModel()
        idle()
        vm.importContent(Uri.fromFile(f))
        await(vm, "内容导入") { it.contentReady || (it.message != null && it.messageIsError) }
        assertTrue("contentReady应为true: ${vm.uiState.value.message}", vm.uiState.value.contentReady)
        assertFalse("不应报错", vm.uiState.value.messageIsError)
        f.delete()
    }

    /** 保存导出: 结果 → saveTo(uri) → 目标文件真实落盘且字节数与结果一致 (用户拿到成品的最后一步) */
    @Test
    fun saveToCopiesResultToTarget() = runBlocking<Unit> {
        val (modelDst, contentDst, wav) = seedFlow()
        val vm = ConvertViewModel()
        idle()
        vm.pickInput(Uri.fromFile(wav))
        await(vm, "输入解码") { it.inputInfo != null }
        vm.convert()
        await(vm, "转换完成") { !it.running && it.message != null }
        assertTrue("转换应成功: ${vm.uiState.value.message}", vm.uiState.value.message?.contains("转换完成") == true)

        val resultFile = File(vm.uiState.value.resultPath!!)
        val dest = File(ApplicationProvider.getApplicationContext<TemplateApplication>().cacheDir, "saved_out.wav")
        dest.delete()
        vm.saveTo(Uri.fromFile(dest))
        // 等消息变成"已保存" — 原消息(转换完成)会让!running&&message!=null的条件提前满足
        await(vm, "保存") { it.message?.contains("已保存") == true }
        assertTrue("保存消息: ${vm.uiState.value.message}", vm.uiState.value.message?.contains("已保存") == true)
        assertTrue("目标文件应存在", dest.exists())
        assertEquals("字节数应与结果一致", resultFile.length(), dest.length())

        modelDst.delete()
        contentDst.delete()
        wav.delete()
        dest.delete()
    }

    /** 超长输入拒绝:10分钟上限 → 明确报错且不接受输入 (优于转换中途 OOM 闪退) */
    @Test
    fun oversizedInputRejectedWithClearMessage() = runBlocking<Unit> {
        val app = ApplicationProvider.getApplicationContext<TemplateApplication>()
        val big = File(app.cacheDir, "toolong.wav")
        WavIo.write(
            big.absolutePath,
            Pcm(FloatArray(16000 * 601) { (0.2f * sin(2.0 * PI * 220.0 * it / 16000)).toFloat() }, 16000),
        )
        val vm = ConvertViewModel()
        idle()
        vm.pickInput(Uri.fromFile(big))
        await(vm, "超长拒绝") { !it.running && it.message != null }
        val s = vm.uiState.value
        assertTrue("msg=${s.message}", s.message?.contains("过长") == true)
        assertNull("不应接受输入", s.inputInfo)
        big.delete()
    }

    /** 运行中取消: 协作式取消落地为"已取消转换", 不产出结果文件 (对比: 空闲取消是 no-op) */
    @Test
    fun cancelDuringConversionStopsAndReports() = runBlocking<Unit> {
        val (modelDst, contentDst, wav) = seedFlow()
        val vm = ConvertViewModel()
        idle()
        vm.pickInput(Uri.fromFile(wav))
        await(vm, "输入解码") { it.inputInfo != null }

        vm.convert()
        await(vm, "转换启动") { it.running }
        vm.cancelConvert() // 进行中取消 → 引擎在下一块边界响应 (秒级)
        await(vm, "取消落地") { !it.running }

        val s = vm.uiState.value
        assertTrue("message=${s.message}", s.message?.contains("已取消") == true)
        assertFalse("取消不应产出可播放结果", s.canPlay)
        val app = ApplicationProvider.getApplicationContext<TemplateApplication>()
        assertFalse(
            "结果文件不应生成",
            File(app.cacheDir, "tyrv_converted.wav").exists(),
        )

        modelDst.delete()
        contentDst.delete()
        wav.delete()
    }

    /**
     * 进程重启恢复路径 (round53的decodeCachedInput): pickInput时输入已拷进cacheDir/INPUT_NAME;
     * 转换成功会把 inputPcm 置null (代码line114/196) → 再次convert必须走 line166 的
     * `inputPcm ?: decodeCachedInput()` 从缓存重解码成功。
     * 此链路 = 用户在转换后重进页面/进程重建时的行为; 若断了, 会被莫名要求重选音频。
     */
    @Test
    fun convertRedecodesFromCacheWhenPcmMissing() = runBlocking<Unit> {
        val (modelDst, contentDst, wav) = seedFlow()
        val vm = ConvertViewModel()
        idle()
        vm.pickInput(Uri.fromFile(wav))
        await(vm, "输入解码") { it.inputInfo != null }
        vm.convert()
        await(vm, "首轮完成") { !it.running && it.message != null }
        assertTrue("首轮应成功: ${vm.uiState.value.message}",
            vm.uiState.value.message?.contains("转换完成") == true)

        // 首轮成功→inputPcm=null → 第二轮只能经缓存重解码 (预检line148: cache存在则放行)
        vm.convert()
        await(vm, "缓存重解码完成") { !it.running && it.message != null }
        assertTrue("第二轮(缓存路径)应成功: ${vm.uiState.value.message}",
            vm.uiState.value.message?.contains("转换完成") == true)

        modelDst.delete()
        contentDst.delete()
        wav.delete()
        File(ApplicationProvider.getApplicationContext<TemplateApplication>().cacheDir, "convert_input_source.bin")
            .delete()
    }

    /**
     * 坏文件拒绝 (round197): pickInput 对非音频字节必须给出明确错误 (读取输入失败),
     * 而不是崩溃或静默 — WavException→MediaCodec双路径都失败后的最终归宿。
     * 若此测试失败且消息为空 = 错误被吞 (输入验证缺口); 若居然成功 = 解码器对垃圾太宽容。
     */
    @Test
    fun pickInputWithCorruptFileReportsError() = runBlocking<Unit> {
        val app = ApplicationProvider.getApplicationContext<TemplateApplication>()
        val fake = File(app.cacheDir, "corrupt_input.wav")
        fake.writeBytes(ByteArray(128) { 0x42 }) // 非WAV/MP4的垃圾字节
        val vm = ConvertViewModel()
        idle()
        vm.pickInput(Uri.fromFile(fake))
        await(vm, "坏文件被拒") { !it.running && it.message != null }
        val msg = vm.uiState.value.message
        assertTrue("应报读取失败而非崩溃/静默: $msg", msg?.contains("读取输入失败") == true)
        fake.delete()
    }

    /**
     * round469 (③取证闭环 #2, 用户: "NPU提示不变"): 完成消息 NPU 证据行四态契约 —
     * 生效 / 回退(原因) / 无证据(疑静默CPU) / 未启用(设置CPU) 必居其一, 且回退优先于生效。
     */
    @Test
    fun providerSummaryDistinguishesCpuOnlyMixedAndMissing() {
        fun calls(line: String) = ConvertViewModel.providerCalls(line)
        assertEquals(1815 to 0, calls("[RVC-PROVIDERS] CPUExecutionProvider kernels=605 calls=1815 trace_us=1493296"))
        assertEquals(0 to 3, calls("[RVC-PROVIDERS] QNNExecutionProvider kernels=1 calls=3 trace_us=100"))
        assertEquals(6 to 3, calls("[RVC-PROVIDERS] CPUExecutionProvider kernels=2 calls=6 trace_us=200, QNNExecutionProvider kernels=1 calls=3 trace_us=100"))
        assertEquals(0 to 0, calls("[RVC-PROVIDERS] unavailable: OrtException"))
    }

    @Test
    fun npuEvidenceSuffixCoversAllFourStates() {
        assertTrue(ConvertViewModel.npuEvidenceSuffix("cpu", null, null, false).contains("未启用"))
        assertTrue(
            ConvertViewModel.npuEvidenceSuffix("htp", "QNN EP 注册失败", null, false)
                .contains("NPU: HTP 回退 CPU(QNN EP 注册失败)")
        )
        assertTrue(
            ConvertViewModel.npuEvidenceSuffix("htp", null, "core.onnx", false)
                .contains("NPU: HTP 生效(core.onnx)")
        )
        val guarded = ConvertViewModel.npuEvidenceSuffix("htp", null, "core.onnx", true)
        assertTrue("整图护栏须进证据行: $guarded", guarded.contains("整图模型"))
        // 回退优先于生效 (混合证据时以回退原因定案)
        assertTrue(ConvertViewModel.npuEvidenceSuffix("htp", "boom", "core.onnx", false).contains("回退"))
        val none = ConvertViewModel.npuEvidenceSuffix("htp", null, null, false)
        assertTrue("无证据态须明示疑静默CPU: $none", none.contains("无HTP活动证据"))
        assertFalse(none.contains("回退"))
    }
}
