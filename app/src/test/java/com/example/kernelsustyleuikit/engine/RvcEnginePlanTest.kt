package com.example.kernelsustyleuikit.engine

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * planChunks 纯函数单测 (round362-365 分块跳过): 被去pad裁掉 / keepTail 不保留 的块不执行;
 * round365 起块网格从 bodyEnd 反向锚定 → keepTail 保留段恒为整块 (每跳恰1块)。
 * 判据 = 计划列表精确匹配 (块边界错误会直接改写输出帧对齐)。
 */
class RvcEnginePlanTest {

    private fun List<IntRange>.str() = joinToString(",") { "${it.first}-${it.last}" }

    @Test
    fun fileModeUsesFixedGridAndCoversFractionalTrim() {
        assertEquals("0-15,16-31,32-44", planChunks(45, 16, 0f, 0, forward = true).str())
        assertEquals("48-63,64-79,80-95,96-111", planChunks(151, 16, 49.5f, 0, forward = true).str())
    }

    @Test
    fun fullModeTilesBackwardFromBodyEnd() {
        // 1.5s 窗: pLen=250, body=[50,200) → 5 块从 bodyEnd 向前铺 (头块 [25,60) 部分
        // 落在去pad区的输出被丢弃; 去pad 尾区的块不再生成)
        val p = planChunks(250, 35, 50f, 0)
        assertEquals("25-59,60-94,95-129,130-164,165-199", p.str())
    }

    @Test
    fun keepTailRunsOnlyTailChunks() {
        // 只留尾部 50 帧 (0.5s hop) → 恰好 2 块 (50/35 上取整)
        val p = planChunks(250, 35, 50f, 50)
        assertEquals("130-164,165-199", p.str())
    }

    @Test
    fun liveL35AlignedRunsExactlyOneChunk() {
        // LiveConverter 1.6s窗/0.35s跳/0.5s pad (round364): pLen=260,
        // 保留段 [175,210) 恰为一块 L35 输出 → 每跳只跑 1 块 (300ms 线的核心前提)
        val p = planChunks(260, 35, 50f, 35)
        assertEquals("175-209", p.str())
    }

    @Test
    fun liveMinWindowOneChunk() {
        // round366 产品最小窗形态 1.0s窗/0.32s跳 (keepTail=32帧 ≤ 35步长):
        // pLen=200 (假特征) / 198 (真 contentvec 差2帧) 两种帧公式都恰 1 块
        assertEquals("115-149", planChunks(200, 35, 50f, 32).str())
        assertEquals("113-147", planChunks(198, 35, 50f, 32).str())
    }

    @Test
    fun liveRealFeatureFrameQuirkStillOneChunk() {
        // 真 contentvec 帧数契约 T=(N-400)/320+1 (假特征 N/320) → pLen 差2帧 (258≠260):
        // 反向锚定下保留段 [173,208) 仍恰为 1 块 — round365 的健壮性回归判据
        val p = planChunks(258, 35, 50f, 35)
        assertEquals("173-207", p.str())
    }

    @Test
    fun dynamicChunkedPlanTilesBackward() {
        // 动态 64帧块/200帧/去pad 50帧: body=[50,150) → 2 块反向铺
        val p = planChunks(200, 64, 50f, 0)
        assertEquals("22-85,86-149", p.str())
    }

    @Test
    fun shortInputFallsBackToForwardGrid() {
        // pLen=20 < 块长 35 (微型输入, s0<0) → 回退正向网格: 唯一块照跑
        val p = planChunks(20, 35, 50f, 5)
        assertEquals("0-19", p.str())
    }

    @Test
    fun batchLongInputTwelveBlocksFromTail() {
        // 批量 500 帧 L35: body=[50,450) → 12 块 (400/35 上取整) 反向铺, 首块 [30,64)
        val p = planChunks(500, 35, 50f, 0)
        assertEquals(12, p.size)
        assertEquals(30, p.first().first)
        assertEquals(449, p.last().last)
    }

    @Test
    fun keepTailLargerThanBodyRunsAllIntersecting() {
        // keepTail 超过保留段全长 → 等价全量
        val p = planChunks(250, 35, 50f, 500)
        assertEquals("25-59,60-94,95-129,130-164,165-199", p.str())
    }
}
