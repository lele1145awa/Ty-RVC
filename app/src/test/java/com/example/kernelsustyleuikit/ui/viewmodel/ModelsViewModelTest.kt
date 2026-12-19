package com.example.kernelsustyleuikit.ui.viewmodel

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.example.kernelsustyleuikit.TemplateApplication
import com.example.kernelsustyleuikit.data.repository.ModelImportException
import com.example.kernelsustyleuikit.data.repository.ModelRepository
import com.example.kernelsustyleuikit.ui.screen.models.ModelsUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * 模型导入/管理编排测试 (Robolectric): 导入成功(索引+自动选中+文件落盘) /
 * 错误模型拒收(文案+半成品清理) / 删除流 / 内容模型导入(冒烟+重复导入清理) /
 * list() 对死条目的对账清理 — 目标"模型导入/校验/多模型管理"的编排层覆盖。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TemplateApplication::class)
class ModelsViewModelTest {

    private fun app() = ApplicationProvider.getApplicationContext<TemplateApplication>()

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    private suspend fun await(vm: ModelsViewModel, what: String, cond: (ModelsUiState) -> Boolean) {
        val deadline = System.currentTimeMillis() + 60_000
        while (System.currentTimeMillis() < deadline) {
            idle()
            if (cond(vm.uiState.value)) return
            delay(50)
        }
        throw AssertionError("等待超时($what): ${vm.uiState.value}")
    }

    private fun rvcSource(): File? = sequenceOf(
        File("src/experimentalAssets/rvc_whole.onnx"),
        File("C:/Users/Administrator/Desktop/Ty_RVC/app/src/experimentalAssets/rvc_whole.onnx"),
        File("src/main/assets/rvc_whole.onnx"),
        File("C:/Users/Administrator/Desktop/Ty_RVC/app/src/main/assets/rvc_whole.onnx"),
    ).firstOrNull { it.exists() }

    private fun contentFixture(): File? = sequenceOf(
        File("D:/DSH_work/contentvec_fp16_fixture.onnx"),
        File("src/experimentalAssets/contentvec_fp16_fixture.onnx"),
    ).firstOrNull { it.exists() }

    private fun stageCopy(name: String, from: File): File {
        val dst = File(app().cacheDir, name)
        from.copyTo(dst, overwrite = true)
        return dst
    }

    /**
     * round386 回归 (用户实测 bug): .pth 导入必须【成对落位】<base>.sin.onnx —
     * 旧实现只挪主模型, 配对正弦模块留在 .pth-stage-*.sin.onnx → validate 找不到
     * <base>.sin.onnx, .pth 导入 100% 报"拆分主模型需要配对正弦模块"。
     */
    @Test
    fun importPthPlacesPairedSinModule() = runBlocking<Unit> {
        val pth = sequenceOf(
            File("D:/DSH/works/Axiaoqiu/shaoyu-xiaoqiu.pth"),
            File("D:/DSH_work/shaoyu-xiaoqiu.pth"),
        ).firstOrNull { it.isFile }
        assumeTrue(".pth 夹具缺失", pth != null)
        val f = stageCopy("xiaoqiu_pair.pth", pth!!)

        val vm = ModelsViewModel()
        idle()
        vm.importModel(Uri.fromFile(f))
        await(vm, ".pth 导入完成") { !it.importing && it.message != null }

        val s = vm.uiState.value
        assertTrue("message=${s.message}", s.message?.contains("已导入") == true)
        assertFalse("不应报错: ${s.message}", s.messageIsError)
        assertEquals("应有1个模型", 1, s.models.size)
        val modelFile = File(s.models[0].filePath)
        assertTrue("主模型落盘: $modelFile", modelFile.exists())
        val sin = File(modelFile.path.removeSuffix(".onnx") + ".sin.onnx")
        assertTrue("配对 .sin.onnx 应成对落位: $sin", sin.exists())
    }

    @Test
    fun importModelHappyPathThenDelete() = runBlocking<Unit> {
        val src = rvcSource()
        assumeTrue("rvc_whole.onnx missing", src != null)
        val f = stageCopy("happy_rvc.onnx", src!!)

        val vm = ModelsViewModel()
        idle()
        vm.importModel(Uri.fromFile(f))
        await(vm, "导入完成") { !it.importing && it.message != null }

        val s = vm.uiState.value
        assertTrue("message=${s.message}", s.message?.contains("已导入") == true)
        assertTrue("message=${s.message}", s.message?.contains("48000 Hz") == true)
        assertFalse("不应报错: ${s.message}", s.messageIsError)
        assertEquals("应有1个模型", 1, s.models.size)
        assertEquals("导入后应自动选中", s.models[0].id, s.selectedId)
        assertTrue("文件应落盘", File(app().filesDir, "models/${s.models[0].id}.onnx").exists())

        // 删除流: 请求 → 确认 → 条目与文件都消失
        vm.requestDelete(s.models[0].id)
        idle()
        assertEquals(s.models[0].id, vm.uiState.value.deletingId)
        vm.confirmDelete()
        idle()
        val after = vm.uiState.value
        assertTrue("删除后应为空: ${after.models}", after.models.isEmpty())
        assertEquals("已删除模型", after.message)
        assertFalse(File(app().filesDir, "models/${s.models[0].id}.onnx").exists())
    }

    @Test
    fun importWrongInputModelRejectedAndCleaned() = runBlocking<Unit> {
        val src = contentFixture()
        assumeTrue("contentvec fixture missing", src != null)
        val f = stageCopy("wrong_inputs.onnx", src!!)

        val vm = ModelsViewModel()
        idle()
        vm.importModel(Uri.fromFile(f))
        await(vm, "拒收完成") { !it.importing && it.message != null }

        val s = vm.uiState.value
        assertTrue("应报错: ${s.message}", s.messageIsError)
        assertTrue("应为输入不兼容: ${s.message}", s.message?.contains("输入不兼容") == true)
        assertTrue("索引应为空", s.models.isEmpty())
        val leftover = File(app().filesDir, "models").listFiles()
        assertTrue("半成品应被清理: ${leftover?.joinToString()}", leftover == null || leftover.isEmpty())
    }

    @Test
    fun importContentModelSmokeAndReimportCleansOld() = runBlocking {
        val src = contentFixture()
        assumeTrue("contentvec fixture missing", src != null)
        val f = stageCopy("content_fx.onnx", src!!)

        val repo = ModelRepository()
        val uri = Uri.fromFile(f)
        val p1 = repo.importContentModel(uri) {}
        assertTrue(File(p1).exists())
        assertEquals(p1, repo.contentModelPath)

        val p2 = repo.importContentModel(uri) {}
        assertNotEquals("重复导入应换新路径", p1, p2)
        assertTrue(File(p2).exists())
        assertFalse("旧内容模型应被清理", File(p1).exists())
        assertEquals(p2, repo.contentModelPath)
    }

    @Test
    fun reimportSameModelKeepsSingleEntry() = runBlocking<Unit> {
        val src = rvcSource()
        assumeTrue("rvc_whole.onnx missing", src != null)
        val f = stageCopy("dup_rvc.onnx", src!!)

        val vm = ModelsViewModel()
        idle()
        vm.importModel(Uri.fromFile(f))
        await(vm, "首次导入") { !it.importing && it.message != null }
        vm.importModel(Uri.fromFile(f))
        await(vm, "重复导入") { !it.importing && it.message != null }

        val s = vm.uiState.value
        assertTrue("重复导入不应报错: ${s.message}", s.message?.contains("已导入") == true)
        assertEquals("同文件重复导入应保持单条 (id=文件名)", 1, s.models.size)

        vm.requestDelete(s.models[0].id)
        idle()
        vm.confirmDelete()
        idle()
        assertTrue("清理后应为空", vm.uiState.value.models.isEmpty())
    }

    @Test
    fun importContentModelRejectsWrongShape() = runBlocking<Unit> {
        // 把 RVC 模型当内容模型导入 → Hubert 侧 input_values 不存在/形状不符 → 明确报错且不留半成品
        val src = rvcSource()
        assumeTrue("rvc_whole.onnx missing", src != null)
        val f = stageCopy("not_contentvec.onnx", src!!)

        val repo = ModelRepository()
        var msg = ""
        try {
            repo.importContentModel(Uri.fromFile(f)) {}
        } catch (e: ModelImportException) {
            msg = e.message ?: ""
        }
        assertTrue("应为内容模型不兼容, 实际: $msg", msg.contains("内容模型不兼容"))
        assertEquals("失败不应写入 content_model", "", repo.contentModelPath)
        val leftovers = File(app().filesDir, "models").listFiles { p -> p.name.startsWith("content_") }
        assertTrue("半成品 content 文件应被清理: ${leftovers?.joinToString()}", leftovers == null || leftovers.isEmpty())
    }

    @Test
    fun selectionPersistsAcrossInstances() = runBlocking<Unit> {
        // 重启后选中模型应还在 (BYO 核心体验: 装一次模型不必每次重选)
        val src = rvcSource()
        assumeTrue("rvc_whole.onnx missing", src != null)
        val f = stageCopy("persist_rvc.onnx", src!!)

        val vm1 = ModelsViewModel()
        idle()
        vm1.importModel(Uri.fromFile(f))
        await(vm1, "导入") { !it.importing && it.message != null }
        // 注意: file:// URI 的 DISPLAY_NAME 查询拿不到名字 → id 会是 model_<时间戳>
        // (真机 SAF content:// 有文件名) → 断言持久化的"同一 id", 不硬编码具体值
        val selectedAfterImport = vm1.uiState.value.selectedId
        assertTrue("首导后应自动选中(非空)", selectedAfterImport.isNotBlank())

        val vm2 = ModelsViewModel() // 新实例 = 模拟重进应用
        idle()
        assertEquals("新实例应回读选中模型", selectedAfterImport, vm2.uiState.value.selectedId)
        assertTrue("新实例应能看到模型", vm2.uiState.value.models.isNotEmpty())

        vm2.requestDelete(selectedAfterImport)
        idle()
        vm2.confirmDelete()
        idle()
        assertTrue("清理后应为空", vm2.uiState.value.models.isEmpty())
    }

    @Test
    fun listReconcilesDeadEntries() {
        val app = app()
        val deadPath = File(app.filesDir, "models/dead_model.onnx").absolutePath
        app.getSharedPreferences("models", Context.MODE_PRIVATE).edit {
            putString(
                "index",
                JSONArray().put(
                    JSONObject().apply {
                        put("id", "dead_model")
                        put("name", "dead")
                        put("path", deadPath)
                        put("size", 1)
                        put("at", 1)
                        put("inputs", JSONArray())
                        put("outputs", JSONArray())
                        put("sr", 48000)
                    },
                ).toString(),
            )
            putString("selected_id", "dead_model")
        }
        val repo = ModelRepository()
        assertTrue("死条目应被对账清理", repo.list().isEmpty())
        assertEquals("选中应被重置", "", repo.selectedId)
    }
}
