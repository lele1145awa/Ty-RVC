package com.example.kernelsustyleuikit.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.example.kernelsustyleuikit.ui.theme.AppSettings
import com.example.kernelsustyleuikit.ui.theme.ColorMode
import com.example.kernelsustyleuikit.ui.theme.MiuixTemplateTheme
import com.example.kernelsustyleuikit.ui.theme.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * round483 (goal-bfd3d03e, 滑动按钮可见性机器化): 悬浮底栏选中胶囊 (非全玻璃态 =
 * indicatorTint 15% 叠容器) 必须与容器可辨 — 用户对胶囊颜色敏感 (round469/470/472
 * 三轮调过: Monet 开=强调色 / 关=灰), 此契约防"胶囊隐形"类回归。
 * 合成=逐通道 sRGB 混合 (与 Compose draw 一致)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class FloatingBottomBarPillVisibilityContractTest {

    @get:Rule
    val rule = createComposeRule()

    private data class Palette(val primary: Color, val surfaceContainer: Color, val surfaceContainerHighest: Color)

    private fun palette(colorMode: ColorMode, keyColor: Int = 0): Palette {
        var out: Palette? = null
        rule.setContent {
            MiuixTemplateTheme(
                appSettings = AppSettings(
                    colorMode = colorMode,
                    keyColor = keyColor,
                    paletteStyle = PaletteStyle.TonalSpot,
                    colorSpec = ColorSpec.SpecVersion.SPEC_2025,
                )
            ) {
                val cs = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
                out = Palette(cs.primary, cs.surfaceContainer, cs.surfaceContainerHighest)
            }
        }
        return out!!
    }

    /** tint @ [alpha] 叠 base (逐通道 sRGB); alpha 与 FloatingBottomBar 胶囊浓度绑定 */
    private fun blend(tint: Color, alpha: Float, base: Color): Color = Color(
        red = tint.red * alpha + base.red * (1f - alpha),
        green = tint.green * alpha + base.green * (1f - alpha),
        blue = tint.blue * alpha + base.blue * (1f - alpha),
    )

    private fun pillVsContainer(tag: String, tint: Color, container: Color, alpha: Float) {
        val pill = blend(tint, alpha, container)
        val d = kotlin.math.abs(pill.luminance() - container.luminance())
        assertTrue(
            "$tag: 选中胶囊(${(alpha * 100).toInt()}%)与容器亮度差 ${(d * 100).toInt()}% < 阈值 2% — 胶囊隐形; " +
                "胶囊=#%08X 容器=#%08X".format(pill.toArgb(), container.toArgb()),
            d >= 0.02f,
        )
    }

    @Test fun pillVisibleMonetOnLight() {
        val p = palette(ColorMode.MONET_LIGHT)
        pillVsContainer("浅色/Monet开(强调色胶囊)", p.primary, p.surfaceContainer, 0.15f)
    }

    @Test fun pillVisibleMonetOnDark() {
        val p = palette(ColorMode.MONET_DARK)
        pillVsContainer("深色/Monet开(强调色胶囊)", p.primary, p.surfaceContainer, 0.15f)
    }

    @Test fun pillVisibleMonetOffLight() {
        val p = palette(ColorMode.LIGHT)
        // round469 定案: Monet 关=灰胶囊; round483 实测深色隐形 → 浓度 25%
        pillVsContainer("浅色/Monet关(灰胶囊)", Color.Gray, p.surfaceContainer, 0.25f)
    }

    @Test fun pillVisibleMonetOffDark() {
        val p = palette(ColorMode.DARK)
        pillVsContainer("深色/Monet关(灰胶囊)", Color.Gray, p.surfaceContainer, 0.25f)
    }

    // round495 (goal): AMOLED 补白 — 纯黑背景下 bar 容器必须可见 (组件 AMOLED 基底
    // surfaceContainerHighest, miuix 亮一阶); 玻璃态另由白边光兜底
    @Test fun barContainerVisibleOnAmoled() {
        val p = palette(ColorMode.DARK_AMOLED)
        for ((name, alpha, hasEdge) in listOf(
            Triple("全玻璃", 0.4f, true),
            Triple("平玻璃", 0.4f, true),
            Triple("素色", 1.0f, false),
        )) {
            // 绑定组件: AMOLED 基底 surfaceContainerHighest (FloatingBottomBar containerBase)
            val container = blend(p.surfaceContainerHighest, alpha, Color.Black)
            val d = kotlin.math.abs(container.luminance() - Color.Black.luminance())
            assertTrue(
                "AMOLED/底栏容器($name) 亮度差 ${(d * 100).toInt()}% < 2% 且无边光兜底 — 底栏隐形; " +
                    "容器=#%08X".format(container.toArgb()),
                hasEdge || d >= 0.02f,
            )
        }
    }

    @Test fun pillVisibleOnAmoled() {
        val p = palette(ColorMode.DARK_AMOLED)
        // 绑定组件: AMOLED 素色容器=surfaceContainerHighest 不透明 (FloatingBottomBar containerBase)
        val container = p.surfaceContainerHighest
        pillVsContainer("AMOLED/Monet关(灰胶囊)", Color.Gray, container, 0.25f)
    }

    @Test fun pillVisibleOnAmoledMonetOn() {
        // round496: AMOLED 强调色胶囊补白
        val p = palette(ColorMode.DARK_AMOLED)
        pillVsContainer("AMOLED/Monet开(强调色胶囊)", p.primary, p.surfaceContainerHighest, 0.15f)
    }

    // round497 (goal): 键色抽样补白 — 键色是用户可调项 (keyColorOptions 12 色),
    // 色板随键色变, 极端亮色系 (黄) 是低对比风险位
    @Test fun pillVisibleKeyColorYellowLight() {
        val p = palette(ColorMode.MONET_LIGHT, 0xFFEB3B.toInt())
        pillVsContainer("浅色/黄键色(强调色胶囊)", p.primary, p.surfaceContainer, 0.15f)
    }

    @Test fun pillVisibleKeyColorYellowDark() {
        val p = palette(ColorMode.MONET_DARK, 0xFFEB3B.toInt())
        pillVsContainer("深色/黄键色(强调色胶囊)", p.primary, p.surfaceContainer, 0.15f)
    }

    @Test fun pillVisibleKeyColorRedLight() {
        val p = palette(ColorMode.MONET_LIGHT, 0xFFF44336.toInt())
        pillVsContainer("浅色/红键色(强调色胶囊)", p.primary, p.surfaceContainer, 0.15f)
    }
}
