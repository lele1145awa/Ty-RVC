package com.example.kernelsustyleuikit.ui.viewmodel

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.example.kernelsustyleuikit.TemplateApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * LiveViewModel (实时变声, 待办7第④步): 就绪推导 + 启动前置守卫 + 权限拒绝文案 —
 * 全部不触碰真麦克风/引擎 (startLive的守卫路径在缺模型时即返回)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TemplateApplication::class)
class LiveViewModelTest {

    private fun idle() {
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    /** 未配置: ready=false */
    @Test
    fun freshStateNotReady() {
        val vm = LiveViewModel()
        vm.refresh()
        idle()
        assertFalse("首装应未就绪", vm.uiState.value.ready)
    }

    /** 模型+内容模型齐备: ready=true (与Convert页同一存储语义) */
    @Test
    fun refreshReadyWhenBothModelsPresent() {
        val app = ApplicationProvider.getApplicationContext<TemplateApplication>()
        val content = File(app.cacheDir, "live_test_content.onnx").apply { writeBytes(byteArrayOf(1)) }
        val model = File(app.cacheDir, "live_test_model.onnx").apply { writeBytes(byteArrayOf(2)) }
        app.getSharedPreferences("models", Context.MODE_PRIVATE).edit {
            putString("content_model", content.absolutePath)
            putString(
                "index",
                org.json.JSONArray().put(
                    org.json.JSONObject().apply {
                        put("id", "livetest")
                        put("name", "实时测试模型")
                        put("path", model.absolutePath)
                        put("size", 2)
                        put("at", 1)
                        put("sr", 48000)
                        put("inputs", org.json.JSONArray().put("phone"))
                        put("outputs", org.json.JSONArray().put("audio"))
                    },
                ).toString(),
            )
            putString("selected_id", "livetest")
        }
        val vm = LiveViewModel()
        vm.refresh()
        idle()
        assertTrue("双模型齐备应就绪", vm.uiState.value.ready)

        content.delete()
        model.delete()
        app.getSharedPreferences("models", Context.MODE_PRIVATE).edit {
            remove("content_model")
            remove("index")
            remove("selected_id")
        }
    }

    /** 未就绪直接startLive: 守卫拦截, 不碰麦克风, 给引导文案 */
    @Test
    fun startLiveWithoutModelsGuardsWithMessage() {
        val vm = LiveViewModel()
        vm.refresh()
        idle()
        vm.startLive()
        idle()
        val s = vm.uiState.value
        assertFalse("不应进入running", s.running)
        assertTrue("应给引导文案: ${s.message}", s.message?.contains("模型") == true)
        assertTrue("应为错误态", s.messageIsError)
    }

    /** 权限被拒: 文案含麦克风关键字 */
    @Test
    fun micDeniedShowsGuidance() {
        val vm = LiveViewModel()
        vm.micDenied()
        idle()
        val s = vm.uiState.value
        assertTrue("文案应含麦克风: ${s.message}", s.message?.contains("麦克风") == true)
        assertTrue(s.messageIsError)
    }

    /** 录制收尾回调 (round305): 有data → recordedPath+导出提示; 空文件(仅44B头) → 清状态不留死路径 */
    @Test
    fun recordingFinishedExposesSavePath() {
        val app = ApplicationProvider.getApplicationContext<TemplateApplication>()
        val rec = File(app.cacheDir, "live_rec_test.wav").apply { writeBytes(ByteArray(44 + 2000)) }
        val empty = File(app.cacheDir, "live_rec_empty.wav").apply { writeBytes(ByteArray(44)) }
        val vm = LiveViewModel()

        vm.onRecordingFinished(rec.absolutePath)
        idle()
        assertEquals(rec.absolutePath, vm.uiState.value.recordedPath)
        assertTrue(
            "文案应提示导出: ${vm.uiState.value.message}",
            vm.uiState.value.message?.contains("保存录音") == true,
        )

        vm.onRecordingFinished(empty.absolutePath)
        idle()
        assertEquals("空文件不留死路径", null, vm.uiState.value.recordedPath)

        rec.delete()
        empty.delete()
    }

    /** 导出 (round305): 注入的输出流收到完整字节→recordedPath清空; 无暂存再导出→错误文案不崩 */
    @Test
    fun saveLiveToCopiesAndClears() {
        val app = ApplicationProvider.getApplicationContext<TemplateApplication>()
        val rec = File(app.cacheDir, "live_rec_export.wav").apply { writeBytes(ByteArray(4096) { it.toByte() }) }
        val vm = LiveViewModel()
        vm.onRecordingFinished(rec.absolutePath)
        idle()

        val target = File(app.cacheDir, "export_target.wav")
        vm.openOutput = { target.outputStream() } // 测试注入: JVM不走contentResolver
        vm.saveLiveTo(android.net.Uri.parse("file://${target.absolutePath}"))
        idle()
        assertEquals("导出后应清暂存", null, vm.uiState.value.recordedPath)
        assertTrue("目标字节应与暂存一致", target.readBytes().contentEquals(rec.readBytes()))
        assertFalse("成功不应是错误态", vm.uiState.value.messageIsError)

        vm.saveLiveTo(android.net.Uri.parse("file:///nowhere.wav"))
        idle()
        assertTrue("无暂存应给错误文案", vm.uiState.value.messageIsError)

        rec.delete()
        target.delete()
    }
}
