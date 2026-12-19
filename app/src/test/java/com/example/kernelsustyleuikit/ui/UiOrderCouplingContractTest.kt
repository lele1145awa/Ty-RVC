package com.example.kernelsustyleuikit.ui

import com.example.kernelsustyleuikit.ui.component.bottombar.BottomBarDestination
import com.example.kernelsustyleuikit.ui.screen.inference.BACKEND_OPTIONS
import com.example.kernelsustyleuikit.ui.screen.inference.FP16_OPTIONS
import com.example.kernelsustyleuikit.ui.screen.inference.backendLabel
import com.example.kernelsustyleuikit.ui.screen.inference.fp16LabelRes
import com.example.kernelsustyleuikit.ui.viewmodel.MainPagerConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * round460 UI 顺序/位置耦合契约锁 (与 z 档位/键色同方扫尾 — "顺序须一致"注释即温床清单):
 * ①后端/fp16 选项↔标签: 映射已单一来源化 (backendLabel/fp16LabelRes), 本测锁选项顺序语义
 *   (index↔值, InferenceViewModel.set*Index 依赖) + 标签互异 (漏补映射即红) + 哨兵钉死。
 * ②底栏三 tab ↔ pager 页序 (0=Home 1=RVC 2=Settings 与 MainPagerConfig.PAGE_COUNT 顺序一致)
 *   — enum 重排/PAGE_COUNT 改动会 tab↔页错位 (点 RVC 进错页) 且无报错。
 */
class UiOrderCouplingContractTest {

    @Test
    fun backendOptionsOrderAndLabelsLocked() {
        assertEquals("后端选项顺序=cpu首位/htp次 (index↔值语义)", listOf("cpu", "htp"), BACKEND_OPTIONS)
        val labels = BACKEND_OPTIONS.map { backendLabel(it) }
        assertEquals("后端标签互异", labels.size, labels.toSet().size)
        assertEquals("cpu→CPU 哨兵", "CPU", backendLabel("cpu"))
        assertEquals("htp→NPU 标签哨兵", "NPU", backendLabel("htp"))
    }

    @Test
    fun fp16OptionsOrderAndLabelsLocked() {
        assertEquals("fp16 选项顺序=默认/强制开/强制关", listOf("", "1", "0"), FP16_OPTIONS)
        val res = FP16_OPTIONS.map { fp16LabelRes(it) }
        assertEquals("fp16 标签资源互异 (漏补映射即红)", res.size, res.toSet().size)
        assertNotEquals(fp16LabelRes(""), fp16LabelRes("1"))
        assertNotEquals(fp16LabelRes("1"), fp16LabelRes("0"))
    }

    @Test
    fun tabOrderMatchesPagerContract() {
        assertEquals(
            "BottomBarDestination 须与 MainPagerConfig.PAGE_COUNT 顺序一致 (错位=点tab进错页)",
            MainPagerConfig.PAGE_COUNT,
            BottomBarDestination.entries.size,
        )
        assertEquals(
            "tab 顺序 0=Home 1=RVC 2=Settings (与 pager 页序一致)",
            listOf("Home", "Rvc", "Setting"),
            BottomBarDestination.entries.map { it.name },
        )
    }
}
