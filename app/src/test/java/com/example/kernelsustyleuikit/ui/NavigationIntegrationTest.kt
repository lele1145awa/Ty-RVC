package com.example.kernelsustyleuikit.ui

import android.content.Context
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.example.kernelsustyleuikit.TemplateApplication
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * 导航集成测试: 真启动 MainActivity → RVC底栏tab落地【父屏=变声转换】 → "RVC设置"行
 * push【子屏=RvcSettings】 → 子屏内变声模型行再push Models → 返回键逐层pop —
 * 覆盖 leaf 冒烟测不到的整条链 (nav3 entryProvider / LocalNavigator / LocalUiMode 分发 /
 * 双UI真渲染 / round315父子屏层级)。
 * 三个 Robolectric 要点:
 *  1) disclaimer 必须在 rule.apply 前种下 (字段初始化早于规则应用), 否则倒计时弹窗阻断交互;
 *  2) compose 的 waitUntil 不驱动 Robolectric 暂停的主 looper → 手动 idle()+轮询替代;
 *  3) Robolectric 默认 locale=en → 断言必须用英文文案 (zh-rCN 资源不生效; translatable=false
 *     的中文键如"内容模型/RVC设置"天然可用)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TemplateApplication::class)
class NavigationIntegrationTest {

    private val disclaimerSeeded: Boolean = run {
        ApplicationProvider.getApplicationContext<TemplateApplication>()
            .getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit { putBoolean("disclaimer_accepted", true) }
        true
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    /** 轮询等待文案节点出现: 每轮 idle 主 looper (推进组合与导航) */
    private fun awaitText(text: String) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()) return
            Thread.sleep(50)
        }
        throw AssertionError("节点未出现: $text (Robolectric locale=en, 断言须用英文文案)")
    }

    /** 轮询等待文案节点消失 (前一页被 push替换/销毁) */
    private fun awaitGone(text: String) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (rule.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()) return
            Thread.sleep(50)
        }
        throw AssertionError("节点未消失: $text")
    }

    private fun gotoSettingsPage() {
        awaitText("设备信息") // Home 首屏组合完成 (设备信息=translatable=false, 双UI同文案)
        // 页面上含"Settings"的有3个节点(顶栏2个文本+底栏Tab) → 用 contentDescription 精准命中 Tab
        rule.onNodeWithContentDescription("设置").performClick()
        // Settings 页组装完成的标志: "发送日志"行 (round519 起"检查更新"卡已隐藏;
        // "悬浮底栏"在主题设置页不在本页 — round519 锚修正)
        awaitText("发送日志")
    }

    /** RVC底栏tab → 父屏(变声转换) → "RVC设置"行 → 子屏 (round315父子屏) */
    private fun gotoRvcPage() {
        awaitText("设备信息") // Home 首屏组合完成 (底栏tab已可点)
        rule.onNodeWithContentDescription("RVC").performClick()
        awaitRvcConvertLanded()
        // 父→子: 点"RVC设置"行 push(Route.RvcSettings)
        rule.onAllNodes(hasText("RVC设置") and hasClickAction()).onFirst()
            .performSemanticsAction(SemanticsActions.OnClick)
        awaitText("模型管理") // round520 父子页: RvcSettings=父页(四分类入口: 模型管理等)
    }

    /** tab切换是pager动画 → awaitText只idle主looper不推进compose时钟 → advanceTimeBy轮询 */
    private fun awaitRvcConvertLanded() {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            rule.mainClock.advanceTimeBy(50L)
            shadowOf(Looper.getMainLooper()).idle()
            if (rule.onAllNodesWithText("变声转换").fetchSemanticsNodes().isNotEmpty()) return
            Thread.sleep(30)
        }
        throw AssertionError("RVC tab未落地变声转换页 (Voice conversion不可见)")
    }

    /** round315父子屏: RVC tab落地页=变声转换(父) → "RVC设置"行进子屏 → 返回键回父屏 */
    @Test
    fun rvcTabShowsConvertPageAndOpensSettings() {
        awaitText("设备信息")
        rule.onNodeWithContentDescription("RVC").performClick()
        awaitRvcConvertLanded()
        rule.onAllNodesWithText("变声转换").onFirst().assertIsDisplayed()
        assertTrue(
            "父屏应有RVC设置入口行",
            rule.onAllNodesWithText("RVC设置").fetchSemanticsNodes().isNotEmpty(),
        )

        rule.onAllNodes(hasText("RVC设置") and hasClickAction()).onFirst()
            .performSemanticsAction(SemanticsActions.OnClick) // 父→子 push
        awaitText("模型管理") // round520 父子页: 父页四分类入口锚
        rule.onAllNodesWithText("模型管理").onFirst().assertIsDisplayed()

        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() } // 子→父 pop
        awaitGone("模型管理")
        awaitText("变声转换")
        assertTrue("disclaimer 应已在规则前种下", disclaimerSeeded)
    }

    /** RVC设置父页→模型管理子页 变声模型行 → push(Route.Models) (round520 父子页) */
    @Test
    fun rvcModelsEntryNavigatesToModelsScreen() {
        gotoRvcPage() // 落 RvcSettings 父页
        rule.onAllNodes(hasText("模型管理") and hasClickAction()).onFirst()
            .performSemanticsAction(SemanticsActions.OnClick) // 父→模型管理子页
        awaitText("变声模型")
        // 文本节点可能未并入 clickable → 找"含文案且带OnClick"的行节点并直接调用其 OnClick 动作
        rule.onNode(hasText("变声模型") and hasClickAction())
            .performSemanticsAction(SemanticsActions.OnClick) // push(Route.Models)
        // 空态文案只在 Models 屏存在 (fresh prefs → 无模型)
        awaitText("还没有导入任何模型, 先导入一个 ONNX 文件。")
        rule.onAllNodesWithText("还没有导入任何模型, 先导入一个 ONNX 文件。")
            .onFirst().assertIsDisplayed()
    }

    /** round304: 设置页不再有"模型管理/推理设置"两行 (与RVC底栏重合的部分已删) */
    @Test
    fun settingsNoLongerShowsRvcRows() {
        gotoSettingsPage()
        assertTrue(
            "设置页不应再有推理设置行",
            rule.onAllNodesWithText("Inference settings").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            "设置页不应再有模型管理行",
            rule.onAllNodesWithText("Models").fetchSemanticsNodes().isEmpty(),
        )
    }

    /** 返回键: 从 push 进的 Models 屏 pop 回模型管理子页 (nav3 backstack 真行为, round520) */
    @Test
    fun backFromModelsReturnsToRvcPage() {
        gotoRvcPage() // 落 RvcSettings 父页
        rule.onAllNodes(hasText("模型管理") and hasClickAction()).onFirst()
            .performSemanticsAction(SemanticsActions.OnClick) // 父→模型管理子页
        awaitText("变声模型")
        rule.onNode(hasText("变声模型") and hasClickAction())
            .performSemanticsAction(SemanticsActions.OnClick)
        awaitText("还没有导入任何模型, 先导入一个 ONNX 文件。") // Models 已 push

        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() } // 返回 → nav3 pop

        awaitGone("还没有导入任何模型, 先导入一个 ONNX 文件。") // Models 已销毁 (round520 中文锚)
        // 恢复校验: 模型管理子页(含"变声模型"行)已回来
        awaitText("变声模型")
        rule.onAllNodesWithText("变声模型").onFirst().assertIsDisplayed()
    }

    /** round329 OOBE 迁移: 老安装 (disclaimer_accepted=true 且无 oobe_completed 键) 不重看向导 */
    @Test
    fun legacyInstallSkipsOobe() {
        awaitText("设备信息") // 直接落 Home (OOBE 未拦截)
        assertTrue(
            "老安装不应看到 OOBE 欢迎步",
            // 欢迎页文字只剩 "Ty RVC"(与主界面顶栏同名会假撞) → 用 OOBE 独有锚点:
            // 欢迎圆钮 contentDescription="开始" 的缺席 (round337b)
            rule.onAllNodesWithContentDescription("开始").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue("disclaimer 种子应在", disclaimerSeeded)
    }

    /**
     * round437 回归锁 (用户bug: "预测性返回开启后会从子页回到父页"): 根因=开关触发
     * activity.recreate() 而 Navigator 只 remember → 重建丢栈弹回父页。修法=栈入
     * rememberSaveable (Route.routeName 序列化)。本测在子屏上 recreate 后必须仍在子屏。
     */
    @Test
    fun navStackSurvivesActivityRecreate() {
        gotoRvcPage() // 落在子屏 RvcSettings 父页 (round520 父子页: 含"模型管理"入口)
        awaitText("模型管理")

        rule.activityRule.scenario.recreate() // = 预测性返回开关切换时的同一动作

        awaitText("模型管理") // 栈若丢 → 回到 Home/"变声转换", 此断言即失败
        rule.onAllNodesWithText("模型管理").onFirst().assertIsDisplayed()
    }
}
