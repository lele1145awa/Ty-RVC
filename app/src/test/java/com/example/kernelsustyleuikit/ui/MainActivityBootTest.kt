package com.example.kernelsustyleuikit.ui

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.test.core.app.ApplicationProvider
import com.example.kernelsustyleuikit.TemplateApplication
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * 应用启动冒烟: MainActivity create+start+resume 不崩 + Compose 宿主挂载成功。
 * 覆盖模板与本项目路由的集成点 (nav3 entryProvider / 主题 / 免责声明流程 / ViewModel 初始化)。
 * sdk33 避开 Application 层 API34+ 的 HiddenApiBypass 路径 (JVM 不可用)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TemplateApplication::class)
class MainActivityBootTest {

    private fun findComposeView(v: View?): ComposeView? {
        if (v == null) return null
        if (v is ComposeView) return v
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                findComposeView(v.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    @Test
    fun activityCreatesResumesAndHostsCompose() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()

        assertNotNull("Activity 应创建", activity)
        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        assertNotNull("应有 content 容器", content)
        assertTrue(
            "应挂载 Compose 宿主 (nav3 路由与主题初始化成功)",
            findComposeView(content) != null,
        )
        // templateApp 已被 Application.onCreate 赋值 (仓库/设置层依赖它)
        val app = ApplicationProvider.getApplicationContext<TemplateApplication>()
        assertTrue("templateApp 应已初始化", app === com.example.kernelsustyleuikit.templateApp)
    }

    /**
     * API34+ 分支实测 (round88 防护的执行证据): sdk34 下走 HiddenApiBypass 路径 —
     * JVM 上 bypass 必抛, runCatching 必须只降级不崩 (此前 sdk33 使该分支从未执行)。
     * 若此测试失败 = API34+ 路径还有未防护的崩点 → 主测机 API37 同样会栽。
     */
    @Test
    @Config(sdk = [34])
    fun api34HiddenApiPathDegradesWithoutCrash() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        assertNotNull("API34分支下 Activity 仍应创建成功 (bypass失败只降级)", activity)
        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        assertNotNull("content 容器应在", content)
        assertTrue("Compose 宿主应在 (启动链未被 bypass 异常打断)", findComposeView(content) != null)
    }

    /**
     * round174 修复的守护: check_update 默认必须 false —
     * checkNewVersion 指向【模板上游】releases, 本项目是未开源 fork →
     * 默认开会让首页在上游发版时误报"有新版本"。此测试失败 = 默认值被改回去了,
     * 需同步确认是否已开源发布(是则连同 TXT 与 Downloader URL 一起改)。
     */
    @Test
    fun homeDefaultsCheckUpdateOffForFork() {
        val vm = com.example.kernelsustyleuikit.ui.viewmodel.HomeViewModel()
        assertTrue(
            "fork阶段 check_update 默认应为 false (防上游版本误报)",
            !vm.uiState.value.checkUpdateEnabled,
        )
    }
}
