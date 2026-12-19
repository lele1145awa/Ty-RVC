package com.example.kernelsustyleuikit.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * round459 键色↔标签映射锁 (与 z 噪声档位同方, 用户主题批改的接口防漂移):
 * 标签此前是 16 项硬编码清单与 listOf(0)+keyColorOptions 位置配对 — 新增键色漏补标签
 * = 两色同标签 (用户选错色且无报错)。本测锁: ①每键色标签资源互异 (漏补即红)
 * ②哨兵对 (红/樱/默认) 语义钉死 ③未知值回退"默认"标签。
 */
class KeyColorLabelMappingTest {

    @Test
    fun everyKeyColorHasDistinctLabel() {
        val res = keyColorOptions.map { keyColorLabelRes(it) }
        assertEquals(
            "键色数应=15 (与标签清单规模一致)",
            15,
            keyColorOptions.size,
        )
        assertEquals(
            "每键色标签资源互异 — 漏补映射=两色同标签 (本断言即红)",
            keyColorOptions.size,
            res.toSet().size,
        )
    }

    @Test
    fun sentinelSemanticsPinned() {
        assertEquals(
            "哨兵 0 = 默认标签",
            com.example.kernelsustyleuikit.R.string.settings_key_color_default,
            keyColorLabelRes(0),
        )
        assertEquals(
            "红 (0xFFF44336) = color_red",
            com.example.kernelsustyleuikit.R.string.color_red,
            keyColorLabelRes(Color(0xFFF44336).toArgb()),
        )
        assertEquals(
            "樱 (0xFFFF9CA8) = color_sakura",
            com.example.kernelsustyleuikit.R.string.color_sakura,
            keyColorLabelRes(Color(0xFFFF9CA8).toArgb()),
        )
        assertNotEquals(
            "红与樱标签不同",
            keyColorLabelRes(Color(0xFFF44336).toArgb()),
            keyColorLabelRes(Color(0xFFFF9CA8).toArgb()),
        )
    }

    @Test
    fun unknownValueFallsBackToDefaultLabel() {
        assertEquals(
            "未知色值回退默认标签",
            com.example.kernelsustyleuikit.R.string.settings_key_color_default,
            keyColorLabelRes(0x00DEAD00),
        )
    }
}
