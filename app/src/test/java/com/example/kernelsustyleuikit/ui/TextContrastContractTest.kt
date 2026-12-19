package com.example.kernelsustyleuikit.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.example.kernelsustyleuikit.ui.theme.AppSettings
import com.example.kernelsustyleuikit.ui.theme.ColorMode
import com.example.kernelsustyleuikit.ui.theme.MaterialTemplateTheme
import com.example.kernelsustyleuikit.ui.theme.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * round484 (goal-bfd3d03e: 机器化视觉自查第三域 — 文本可读性):
 * WCAG 相对亮度对比度契约 — 卡片正文/小字与卡片容器、底栏 tab 文字与合成容器
 * 必须可读 (正文≥4.5:1, 次要小字≥3:1)。失败信息带实际对比度+ARGB。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TextContrastContractTest {

    @get:Rule
    val rule = createComposeRule()

    private data class Palette(
        val onSurface: Color,
        val onSurfaceVariant: Color,
        val surfaceBright: Color,
        val surfaceContainer: Color,
        val surfaceContainerHighest: Color,
        val surface: Color,
    )

    private fun palette(colorMode: ColorMode): Palette {
        var out: Palette? = null
        rule.setContent {
            MaterialTemplateTheme(
                appSettings = AppSettings(
                    colorMode = colorMode,
                    keyColor = 0,
                    paletteStyle = PaletteStyle.TonalSpot,
                    colorSpec = ColorSpec.SpecVersion.SPEC_2025,
                )
            ) {
                val cs = androidx.compose.material3.MaterialTheme.colorScheme
                out = Palette(cs.onSurface, cs.onSurfaceVariant, cs.surfaceBright, cs.surfaceContainer, cs.surfaceContainerHighest, cs.surface)
            }
        }
        return out!!
    }

    private fun ratio(a: Color, b: Color): Float {
        val l1 = a.luminance().coerceIn(0f, 1f)
        val l2 = b.luminance().coerceIn(0f, 1f)
        val hi = maxOf(l1, l2)
        val lo = minOf(l1, l2)
        return (hi + 0.05f) / (lo + 0.05f)
    }

    private fun blend(tint: Color, alpha: Float, base: Color): Color = Color(
        red = tint.red * alpha + base.red * (1f - alpha),
        green = tint.green * alpha + base.green * (1f - alpha),
        blue = tint.blue * alpha + base.blue * (1f - alpha),
    )

    private fun assertRatio(tag: String, fg: Color, bg: Color, min: Float) {
        val r = ratio(fg, bg)
        assertTrue(
            "$tag: 对比度 %.2f:1 < $min:1 — 可读性不足; 前景=#%08X 背景=#%08X".format(
                r, fg.toArgb(), bg.toArgb(),
            ),
            r >= min,
        )
    }

    @Test fun cardBodyTextLight() {
        val p = palette(ColorMode.LIGHT)
        assertRatio("浅色/卡片正文", p.onSurface, p.surfaceBright, 4.5f)
    }

    @Test fun cardBodyTextDark() {
        val p = palette(ColorMode.DARK)
        assertRatio("深色/卡片正文", p.onSurface, p.surfaceBright, 4.5f)
    }

    @Test fun cardCaptionTextLight() {
        val p = palette(ColorMode.LIGHT)
        assertRatio("浅色/卡片小字", p.onSurfaceVariant, p.surfaceBright, 3f)
    }

    @Test fun cardCaptionTextDark() {
        val p = palette(ColorMode.DARK)
        assertRatio("深色/卡片小字", p.onSurfaceVariant, p.surfaceBright, 3f)
    }

    // 三态容器 (全玻璃 0.4 / 平玻璃 0.5 / 素色 0.8) 合成后 tab 文字可读
    // (每方法一次 palette — createComposeRule 每测只允许一次 setContent)
    private fun assertBarTabs(mode: ColorMode) {
        val p = palette(mode)
        for ((name, alpha) in listOf("全玻璃" to 0.4f, "平玻璃" to 0.5f, "素色" to 0.8f)) {
            val container = blend(p.surfaceContainer, alpha, p.surface)
            assertRatio("${mode.name}/底栏tab($name)", p.onSurface, container, 4.5f)
        }
    }

    @Test fun bottomBarTabTextLight() = assertBarTabs(ColorMode.LIGHT)
    @Test fun bottomBarTabTextDark() = assertBarTabs(ColorMode.DARK)

    // round496 (goal): AMOLED 补白 — 纯黑背景下的文本对比度 (原只测 LIGHT/DARK)
    @Test fun cardTextAmoled() {
        val p = palette(ColorMode.DARK_AMOLED)
        assertRatio("AMOLED/卡片正文", p.onSurface, p.surfaceBright, 4.5f)
        assertRatio("AMOLED/卡片小字", p.onSurfaceVariant, p.surfaceBright, 3f)
    }

    @Test fun bottomBarTabTextAmoled() {
        // 绑定组件: AMOLED 底栏基底 surfaceContainerHighest (FloatingBottomBar containerBase)
        val p = palette(ColorMode.DARK_AMOLED)
        for ((name, alpha) in listOf("全玻璃" to 0.4f, "平玻璃" to 0.4f, "素色" to 1.0f)) {
            val container = blend(p.surfaceContainerHighest, alpha, Color.Black)
            assertRatio("AMOLED/底栏tab($name)", p.onSurface, container, 4.5f)
        }
    }
}
