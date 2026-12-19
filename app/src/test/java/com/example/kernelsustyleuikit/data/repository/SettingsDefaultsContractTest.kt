package com.example.kernelsustyleuikit.data.repository

import com.example.kernelsustyleuikit.TemplateApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * round453 用户明示默认值契约锁 (防默认回翻, 全新安装语义 — 每测独立空 prefs):
 *  ①enableFloatingBottomBar 默认 true — round516 用户: "把悬浮底栏开启设为默认"
 *    (覆盖 round453"默认非悬浮旧样式"决策)
 *  ②floatingBottomBarStyle 默认 1 (玻璃) — round516 用户: "把样式默认换成玻璃"
 *    (覆盖 0.0.197 默认素色胶囊)
 *  ③zNoiseLevel 默认 "high" — round510 用户定 (原 round433 默认 off)
 *  ④enablePredictiveBack 默认 false (预测性返回保持关, 开启须用户显式操作)
 * 既有默认锁盘点 (round453): 推理五旋钮=InferenceViewModelTest / check_update=MainActivityBootTest /
 * liveFeatureCache / RvcEngine.Config — 本类补 UI/模型层用户明示项。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TemplateApplication::class)
class SettingsDefaultsContractTest {

    @Test
    fun floatingBottomBarDefaultsToEnabled() {
        val repo = SettingsRepositoryImpl()
        assertTrue(
            "悬浮底栏默认开启 (用户 round516: 把悬浮底栏开启设为默认)",
            repo.enableFloatingBottomBar,
        )
        assertEquals("悬浮底栏样式默认=玻璃 (用户 round516)", 1, repo.floatingBottomBarStyle)
    }

    @Test
    fun f0SourceDefaultsToBuiltin() {
        // round526 (用户: "默认是内置的fcpe") — F0 来源默认 builtin (内置 FCPE)
        val models = ModelRepository()
        assertEquals("F0 来源默认内置 FCPE (用户 round526/527)", "builtin", models.inferF0Source)
    }

    @Test
    fun zNoiseDefaultsToMid() {
        val models = ModelRepository()
        // round510 (用户: "采样噪声默认值设为高") — 覆盖 round433 默认关断决策
        assertEquals("z 采样噪声默认中 (用户指令 round511)", "mid", models.zNoiseLevel)
    }
    @Test
    fun predictiveBackDefaultsOff() {
        val repo = SettingsRepositoryImpl()
        assertFalse("预测性返回默认关 (开启须用户显式操作)", repo.enablePredictiveBack)
    }
}
