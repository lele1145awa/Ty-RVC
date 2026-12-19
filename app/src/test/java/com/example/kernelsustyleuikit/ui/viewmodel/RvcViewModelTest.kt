package com.example.kernelsustyleuikit.ui.viewmodel

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.example.kernelsustyleuikit.TemplateApplication
import com.example.kernelsustyleuikit.templateApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * RvcViewModel (RVC主页状态, round266): refresh() 的状态推导是其核心逻辑 —
 * 内容模型路径存在性 + 选中变声模型回读。与 Convert 页共享 ModelRepository 同一存储。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TemplateApplication::class)
class RvcViewModelTest {

    private fun idle() {
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    /** 未配置时: 两模型均 not-ready (首装首开的真实状态) */
    @Test
    fun freshStateShowsBothNotReady() {
        val vm = RvcViewModel()
        idle()
        val s = vm.uiState.value
        assertFalse("内容模型应未就绪", s.contentReady)
        assertFalse("变声模型应未选中", s.modelReady)
        assertEquals("", s.modelName)
    }

    /** 配置齐备时: 状态推导正确 (与Convert页同一存储, 语义必须一致) */
    @Test
    fun refreshDerivesContentAndModelState() {
        val app = ApplicationProvider.getApplicationContext<TemplateApplication>()
        // 内容模型: 写路径 + 文件落盘 — content_model 在 "models" prefs (ModelRepository.prefs实证)
        val content = File(app.cacheDir, "rvc_vm_test_content.onnx")
        content.writeBytes(byteArrayOf(1, 2, 3))
        app.getSharedPreferences("models", Context.MODE_PRIVATE).edit {
            putString("content_model", content.absolutePath)
        }
        // 变声模型: 写索引+选中 (与ConvertVMTest.seedFlow同结构)
        val model = File(app.cacheDir, "rvc_vm_test_model.onnx")
        model.writeBytes(byteArrayOf(9, 9))
        app.getSharedPreferences("models", Context.MODE_PRIVATE).edit {
            putString(
                "index",
                // toModel()短键名(name/path/size/at/sr)+必需inputs/outputs — 手写长键名会被当缺字段静默丢弃
                org.json.JSONArray().put(
                    org.json.JSONObject().apply {
                        put("id", "vmtest")
                        put("name", "VM测试模型")
                        put("path", model.absolutePath)
                        put("size", 3)
                        put("at", 1)
                        put("sr", 48000)
                        put("inputs", org.json.JSONArray().put("phone"))
                        put("outputs", org.json.JSONArray().put("audio"))
                    },
                ).toString(),
            )
            putString("selected_id", "vmtest")
        }

        val vm = RvcViewModel()
        idle()
        val s = vm.uiState.value
        assertTrue("内容模型应就绪", s.contentReady)
        assertEquals("rvc_vm_test_content.onnx", s.contentName)
        assertTrue("变声模型应选中", s.modelReady)
        assertEquals("VM测试模型", s.modelName)
        assertTrue("详情应含采样率", s.modelDetail.contains("48000"))

        // 清理
        content.delete()
        model.delete()

        app.getSharedPreferences("models", Context.MODE_PRIVATE).edit {
            remove("index")
            remove("selected_id")
        }
    }

    /** 模型被删(死条目)时: 优雅回 not-ready, 不崩 — 与ModelsVM的list()死条目对账同语义 */
    @Test
    fun refreshWithDeadEntryFallsBackToNotReady() {
        val app = ApplicationProvider.getApplicationContext<TemplateApplication>()
        app.getSharedPreferences("models", Context.MODE_PRIVATE).edit {
            putString(
                "index",
                org.json.JSONArray().put(
                    org.json.JSONObject().apply {
                        put("id", "dead")
                        put("name", "已删除")
                        put("path", "/nonexistent/gone.onnx")
                        put("size", 1)
                        put("at", 1)
                        put("sr", 44100)
                        put("inputs", org.json.JSONArray().put("phone"))
                        put("outputs", org.json.JSONArray().put("audio"))
                    },
                ).toString(),
            )
            putString("selected_id", "dead")
        }
        val vm = RvcViewModel()
        idle()
        assertFalse("死条目应视为未选中", vm.uiState.value.modelReady)

        app.getSharedPreferences("models", Context.MODE_PRIVATE).edit {
            remove("index")
            remove("selected_id")
        }
    }
}
