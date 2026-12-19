package com.example.kernelsustyleuikit.ui

import android.os.Looper
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.unit.dp
import com.example.kernelsustyleuikit.TemplateApplication
import com.example.kernelsustyleuikit.data.repository.SettingsRepositoryImpl
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * 首启 OOBE 向导流程 (round329, 取代原 DisclaimerFlowTest — 免责弹窗已并入 OOBE 免责步):
 *  1) fresh prefs 首启必须落在欢迎步 (进不了向导=用户被挡在门外);
 *  2) 免责步 5s 锁: 倒计时中文案带（N s）, 到点后才出现可点的同意;
 *  3) 全流程: 欢迎→免责→权限→外观→完成 → 主界面 + 双键落盘;
 *     外观步切到 Material 后必须仍在向导内 (step 状态提升防主题子树重建重置 — 本测试的回归锚)。
 * Robolectric 要点: 与 NavigationIntegration 同款 — 手动 idle()+advanceTimeBy 轮询
 * (compose waitUntil 不驱动 Robolectric 主 looper); autoAdvance=false 冻结倒计时便于断言锁;
 * translatable=false 中文键在 locale=en 下天然可断言。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TemplateApplication::class)
class OobeFlowTest {

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    /** 轮询等待文案 (每轮推进50ms组合时钟+idle主looper) — autoAdvance=false 下仍可用 */
    private fun awaitText(text: String, substring: Boolean = false) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            rule.mainClock.advanceTimeBy(50L)
            shadowOf(Looper.getMainLooper()).idle()
            if (rule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()) return
            Thread.sleep(30)
        }
        dumpTreeForDiagnosis()
        throw AssertionError("节点未出现: $text (substring=$substring)")
    }

    /** 诊断: 打印当前语义树全部文本 (区分 空树/主界面误渲染/文案不符) */
    private fun dumpTreeForDiagnosis() {
        try {
            val nodes = rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("all") { true })
                .fetchSemanticsNodes()
            println("DEBUG NODE COUNT=${nodes.size}")
            nodes.forEach { n ->
                try {
                    val txt = n.config[androidx.compose.ui.semantics.SemanticsProperties.Text]
                    println("DEBUG TEXT: ${txt.joinToString("|") { it.text }}")
                } catch (_: IllegalStateException) {
                    // 无 Text 键的节点
                }
            }
        } catch (e: Throwable) {
            println("DEBUG DUMP FAILED: $e")
        }
    }

    private fun assertNoText(text: String) {
        shadowOf(Looper.getMainLooper()).idle()
        rule.mainClock.advanceTimeBy(50L)
        assertTrue(
            "不应出现: $text",
            rule.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty(),
        )
    }

    /** round517-518 滑到底门槛: 反复上滑直至"请滑动阅读至底部"提示消失 (= 到底,
     *  产品语义同源判定; swipe 惯性距离不定, 以提示消失为准不数次数) */
    private fun scrollAgreementToBottom() {
        repeat(30) {
            if (rule.onAllNodesWithText("请滑动阅读至底部").fetchSemanticsNodes().isEmpty()) return
            rule.onAllNodes(hasScrollAction()).onFirst().performTouchInput { swipeUp() }
            rule.mainClock.advanceTimeBy(500L)
            shadowOf(Looper.getMainLooper()).idle()
        }
        throw AssertionError("滑动 30 次仍未到底 (提示未消失)")
    }

    /** 等某文案收敛到唯一节点 — AnimatedContent 转场期间新旧页短暂并存 (如两步都有"下一步") */
    private fun awaitSingle(text: String) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            rule.mainClock.advanceTimeBy(50L)
            shadowOf(Looper.getMainLooper()).idle()
            if (rule.onAllNodesWithText(text).fetchSemanticsNodes().size == 1) return
            Thread.sleep(30)
        }
        throw AssertionError("唯一节点未收敛: $text")
    }

    @Test
    fun firstRunShowsWelcomeStep() {
        awaitText("Ty RVC")
        // 主界面 (底栏) 不应同时可见 — OOBE 期间主界面不组合
        assertNoText("设备信息")
    }

    @Test
    fun rapidTapStartPlaysTransitionOnce() {
        // round344 回归: 欢迎页连点不应重播放大转场/不应卡死 (旧 bug: 每次点击重启动画)。
        // 冻结时钟下注入连点 = 帧间真连点 (autoAdvance 下 performClick 会 idle 到动画完成,
        // 节点换代后第二次点击报 stale)
        rule.mainClock.autoAdvance = false
        awaitText("Ty RVC")
        val arrow = rule.onNodeWithContentDescription("开始")
        arrow.performClick()
        arrow.performClick()
        arrow.performClick()
        rule.mainClock.autoAdvance = true
        awaitText("用户协议")
        awaitSingle("用户协议") // 收敛=转场只走一遍, 无重复层
    }

    @Test
    fun disclaimerStepLocksUntilCountdownDone() {
        rule.mainClock.autoAdvance = false
        awaitText("Ty RVC")
        // 高度断言=零尺寸回归防线 (round331: weight挤压曾把圆钮压成0 bounds →
        // performClick 坐标注入打到(0,0)必 miss, 表现为点击后步骤不推进)
        val arrow = rule.onNodeWithContentDescription("开始")
        arrow.assert(hasClickAction())
        arrow.assertHeightIsAtLeast(48.dp)
        arrow.performClick()
        awaitText("用户协议")
        // round521 (用户插话: 15s 进页即计时, 滑到底门槛保留) — 未滑到底 →
        // 按钮=滑动提示 (文案优先于倒计时), 倒计时后台已走
        assertTrue(
            "未滑到底应显示滑动提示",
            rule.onAllNodesWithText("请滑动阅读至底部").fetchSemanticsNodes().isNotEmpty(),
        )
        // 烧完 15s 阅读锁 (进页即计时 → 直接推进 16s)
        rule.mainClock.advanceTimeBy(16_000L)
        rule.mainClock.autoAdvance = true
        scrollAgreementToBottom() // 滑到底门槛 → 提示消失, 倒计时已完 → 终文案
        awaitText("我已知晓并同意")
        assertTrue(
            "倒计时应已结束 (无括号文案)",
            rule.onAllNodesWithText("我已知晓并同意（", substring = true)
                .fetchSemanticsNodes().isEmpty(),
        )
        rule.onNodeWithText("我已阅读并同意《用户协议》").performScrollTo().performClick()
        rule.onNodeWithText("我已知晓并同意").performClick()
        awaitText("隐私政策") // 同意用户协议 → 隐私政策步 (round518)
    }

    @Test
    fun fullFlowCompletesAndPersists() {
        rule.mainClock.autoAdvance = false
        awaitText("Ty RVC")
        rule.onNodeWithContentDescription("开始").performClick()
        awaitText("用户协议")
        rule.mainClock.advanceTimeBy(16_000L) // round521: 15s 锁进页即走, 直接烧完
        rule.mainClock.autoAdvance = true
        scrollAgreementToBottom() // 滑到底门槛
        awaitText("我已知晓并同意")
        // 勾选门控 (条款勾选后方可同意): 勾选项在长条款可滚内容底部 —
        // 必须先 performScrollTo 滚到可视区 (折叠外点击注入会落空)
        rule.onNodeWithText("我已阅读并同意《用户协议》").performScrollTo().performClick()
        rule.onNodeWithText("我已知晓并同意").performClick()
        // 隐私政策步 (round518): 同款滑到底+勾选门槛 (15s 进页即走)
        awaitText("隐私政策")
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(16_000L)
        rule.mainClock.autoAdvance = true
        scrollAgreementToBottom()
        awaitText("我已知晓并同意")
        rule.onNodeWithText("我已阅读并同意《隐私政策》").performScrollTo().performClick()
        rule.onNodeWithText("我已知晓并同意").performClick()
        awaitText("权限申请")
        // 权限步: 不申请麦克风直接下一步 (可跳过语义) — round343 全 OOBE 统一「下一步」
        awaitSingle("下一步")
        rule.onNodeWithText("下一步").performClick()
        // 模型导入步 (round341 新增): 导入前说明弹窗 (round378, 与 RVC 标签页同款)
        // — 点导入槽 → 弹窗讲清内容/格式 → Cancel 关闭 → 走「跳过」路径
        awaitText("导入模型")
        rule.onAllNodesWithText("导入").onFirst().performClick()
        awaitText("导入内容模型") // 弹窗标题 (round320 文案, translatable=false)
        rule.onNodeWithText("取消").performClick()
        assertNoText("导入内容模型")
        rule.onNodeWithText("跳过").performClick()
        awaitText("选择外观")
        // 外观步切到 Material: 主题子树会整体重建 — step 必须仍在外观步 (状态提升回归锚)
        rule.onNodeWithText("Material 3").performClick()
        awaitText("选择外观")
        awaitSingle("下一步")
        rule.onNodeWithText("下一步").performClick()
        awaitText("一切就绪")
        rule.onNodeWithText("开始使用").performClick()
        // 进入主界面 (Home 首屏锚点与 NavigationIntegration 同)
        awaitText("设备信息")
        assertNoText("一切就绪")

        val repo = SettingsRepositoryImpl()
        assertTrue("完成应写 disclaimer_accepted", repo.disclaimerAccepted)
        assertTrue("完成应写 oobe_completed", repo.oobeCompleted)
    }

    @Test
    fun freshInstallHasNoOobeFlags() {
        // 反向锚: 全新安装 (未走完成流程) 两键都应为 false — 防 getter 迁移逻辑误判
        val repo = SettingsRepositoryImpl()
        assertFalse("fresh 不应有 disclaimer_accepted", repo.disclaimerAccepted)
        assertFalse("fresh 不应有 oobe_completed", repo.oobeCompleted)
        awaitText("Ty RVC")
    }
}
