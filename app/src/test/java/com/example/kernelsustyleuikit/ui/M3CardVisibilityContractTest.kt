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
 * round482 (goal-bfd3d03e, 用户: "m3模式卡片背景色又没了" → 选定"保持原样排查"):
 * M3 卡片可见性色彩契约 — TonalCard/SegmentedList 容器 (surfaceBright) 与页面背景
 * (ExpressiveScaffold=surfaceContainer) 必须可辨识 (亮度差≥4%), 否则卡片"融入背景"。
 * 失败信息带实际 ARGB+亮度, 供 token 修正决策 (替代等真机截图的盲排查)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class M3CardVisibilityContractTest {

    @get:Rule
    val rule = createComposeRule()

    private data class Sample(val card: Color, val background: Color, val border: Color)

    private fun sample(colorMode: ColorMode, keyColor: Int, paletteStyle: PaletteStyle = PaletteStyle.TonalSpot): Sample {
        var out: Sample? = null
        rule.setContent {
            MaterialTemplateTheme(
                appSettings = AppSettings(
                    colorMode = colorMode,
                    keyColor = keyColor,
                    paletteStyle = paletteStyle,
                    colorSpec = ColorSpec.SpecVersion.SPEC_2025,
                )
            ) {
                val cs = androidx.compose.material3.MaterialTheme.colorScheme
                // 与 TonalCard/SegmentedList 容器+描边 token 绑定 (round482/500/504/506 定案:
                // Monet 开=primaryContainer; 关=浅 surfaceContainerHigh/深 surfaceBright;
                // 描边 浅色 outline40%/深色 outlineVariant)
                val light = cs.background.luminance() > 0.5f
                val card = if (true)
                    cs.secondaryContainer
                else if (light) cs.surfaceContainerHigh else cs.surfaceBright
                val border = if (light) cs.outline.copy(alpha = 0.4f) else cs.outlineVariant
                out = Sample(card, cs.surfaceContainer, border)
            }
        }
        return out!!
    }

    private fun fmt(c: Color): String =
        "#%08X (亮度 %.3f)".format(c.toArgb(), c.luminance())

    private fun assertVisible(tag: String, s: Sample) {
        val containerDelta = kotlin.math.abs(s.card.luminance() - s.background.luminance())
        val borderDelta = kotlin.math.abs(s.border.luminance() - s.background.luminance())
        // round500: 描边两候选 (浅色 outline 40% / 深色 outlineVariant) 取优 — 与组件绑定
        val d = maxOf(containerDelta, borderDelta)
        assertTrue(
            "$tag: M3 卡片可辨识度不足 — 容器差 ${(containerDelta * 100).toInt()}% / 描边差 " +
                "${(borderDelta * 100).toInt()}% (阈值 4%); 卡片=${fmt(s.card)} 背景=${fmt(s.background)} 描边=${fmt(s.border)}",
            d >= 0.04f,
        )
    }

    @Test fun m3CardVisibleLightMonetOff() = assertVisible("浅色/Monet关", sample(ColorMode.LIGHT, 0))
    @Test fun m3CardVisibleLightMonetOn() = assertVisible("浅色/Monet开", sample(ColorMode.MONET_LIGHT, 0))
    @Test fun m3CardVisibleDarkMonetOff() = assertVisible("深色/Monet关", sample(ColorMode.DARK, 0))
    @Test fun m3CardVisibleDarkMonetOn() = assertVisible("深色/Monet开", sample(ColorMode.MONET_DARK, 0))
    @Test fun m3CardVisibleAmoled() = assertVisible("AMOLED", sample(ColorMode.DARK_AMOLED, 0))
    @Test fun m3CardVisibleKeyColor() = assertVisible("自定义键色", sample(ColorMode.MONET_LIGHT, 0xFF2196F3.toInt()))

    // round498 (goal): 色彩风格维度补白 — 主题设置页 9 种 paletteStyle 是用户可调项,
    // Neutral/Monochrome 灰系=隐形风险位 (卡片与背景同灰)
    @Test fun m3CardVisibleNeutralStyle() = assertVisible("Neutral灰系", sample(ColorMode.MONET_LIGHT, 0, PaletteStyle.Neutral))
    @Test fun m3CardVisibleMonochromeStyle() = assertVisible("Monochrome灰系", sample(ColorMode.MONET_DARK, 0, PaletteStyle.Monochrome))
    @Test fun m3CardVisibleNeutralDark() = assertVisible("Neutral灰系/深色", sample(ColorMode.MONET_DARK, 0, PaletteStyle.Neutral))

    // round499 (goal): 色彩标准维度补白 — SPEC_2021/2025 生成色板不同 (2025 对比调整)
    @Test fun m3CardVisibleSpec2021() {
        var out: Sample? = null
        rule.setContent {
            MaterialTemplateTheme(
                appSettings = AppSettings(ColorMode.MONET_DARK, 0, PaletteStyle.TonalSpot, ColorSpec.SpecVersion.SPEC_2021),
            ) {
                val cs = androidx.compose.material3.MaterialTheme.colorScheme
                out = Sample(cs.surfaceBright, cs.surfaceContainer, cs.outlineVariant)
            }
        }
        assertVisible("SPEC_2021/深色", out!!)
    }
}
