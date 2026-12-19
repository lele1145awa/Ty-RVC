package com.example.kernelsustyleuikit.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * LiveConverter 纯函数 (待办7第③步): 拼接数学无真机可测 —
 * newTail=时间轴对齐(窗口尾=本跳新增), crossfade=扣留尾段线性混合(消跳变爆音)。
 */
class LiveConverterTest {

    @Test
    fun newTailTakesLastHopSamples() {
        // 窗口输出48000样本(1s@48k), 跳=24000 → 尾段=后半
        val out = FloatArray(48000) { it.toFloat() }
        val tail = LiveConverter.newTail(out, 24000)
        assertEquals(24000, tail.size)
        assertEquals(24000f, tail[0])      // 窗口第24000个样本起
        assertEquals(47999f, tail[23999])  // 直到末尾
    }

    @Test
    fun newTailShortWindowReturnsAll() {
        // 输出比跳还短 (启动瞬间) → 全给
        val out = FloatArray(100) { it.toFloat() }
        val tail = LiveConverter.newTail(out, 24000)
        assertEquals(100, tail.size)
        assertEquals(0f, tail[0])
        assertEquals(99f, tail[99])
    }

    @Test
    fun crossfadeMixesHeadOverFadeLen() {
        // held=全1.0, next=全0.0, fade=4 → 前4样本从1线性降到0附近, 之后保持next
        val held = FloatArray(4) { 1f }
        val next = FloatArray(16) { 0f }
        val mixed = LiveConverter.crossfade(held, next, fadeLen = 4)
        assertEquals(16, mixed.size)
        assertEquals(1f, mixed[0], 0.01f)          // i=0 → a=0 → 全held
        assertEquals(1f - (1f / 3f), mixed[1], 0.01f) // i=1 → a=1/3
        assertEquals(0f, mixed[3], 0.01f)           // i=3=f-1 → a=1 → 全next (边界零台阶)
        assertEquals(0f, mixed[4])                  // fade区外 = 纯next
        assertEquals(0f, mixed[15])
    }

    @Test
    fun crossfadeZeroFadeIsDirectConcatHead() {
        val held = FloatArray(8) { 1f }
        val next = FloatArray(8) { 0f }
        val mixed = LiveConverter.crossfade(held, next, fadeLen = 0)
        assertArrayEquals(next, mixed, 0f) // fade=0 → 直接用next (无混合)
    }

    @Test
    fun crossfadeClampsOversizedFade() {
        // fade请求大于任一侧 → 钳到min (held=2,next=4,fade=99 → 只混2)
        val held = FloatArray(2) { 1f }
        val next = FloatArray(4) { 0f }
        val mixed = LiveConverter.crossfade(held, next, fadeLen = 99)
        assertEquals(4, mixed.size)
        assertEquals(1f, mixed[0], 0.01f)
        assertEquals(0f, mixed[2])             // 超出held长度处 = 纯next
    }

    /** HopStats (⑤延迟埋点): 均值=滑窗和/个数, 峰值=窗口最大 */
    @Test
    fun hopStatsTracksAvgAndMax() {
        val s = HopStats(window = 5)
        s.add(100); s.add(200); s.add(300)
        assertEquals(200L, s.avgMs)   // (100+200+300)/3 — 字面量带L, 否则Integer≠Long断言假失败
        assertEquals(300L, s.maxMs)
        s.add(50)
        assertEquals(162L, s.avgMs)   //650/4 整除
        assertEquals(300L, s.maxMs)
    }

    /** 滑动窗淘汰: 窗口满后最旧出列 — 峰值随旧峰淘汰而回落 (真机判读不被历史极值钉死) */
    /** round395 防饿死阶梯: 超时拉大 / 低载回落 / 边界钳制 (纯函数锁测) */
    @Test
    fun nextHopSecStretchesOnOverrunAndFallsBack() {
        val eq = { exp: Float, act: Float ->
            org.junit.Assert.assertEquals("期望$exp 实际$act", exp.toDouble(), act.toDouble(), 1e-3)
        }
        // 超时 (计算 > 跳长×0.85) → 沿阶梯拉大: 0.32→0.7→1.0
        eq(0.7f, LiveConverter.nextHopSec(0.32f, 400f, 0.32f, 1.0f))
        eq(1.0f, LiveConverter.nextHopSec(0.7f, 800f, 0.32f, 1.0f))
        // 顶格不越界 (maxSec 钳制)
        eq(1.0f, LiveConverter.nextHopSec(1.0f, 5000f, 0.32f, 1.0f))
        // 低载回落 (<跳长×0.45)
        eq(0.7f, LiveConverter.nextHopSec(1.0f, 200f, 0.32f, 1.0f))
        // 适中 → 不动
        eq(0.7f, LiveConverter.nextHopSec(0.7f, 500f, 0.32f, 1.0f))
        eq(0.32f, LiveConverter.nextHopSec(0.32f, 100f, 0.32f, 1.0f))
    }

    @Test
    fun stablePresetRaisesFloorButKeepsAdaptation() {
        val low = LiveConverter.baseHopSec(false)
        val stable = LiveConverter.baseHopSec(true)
        assertEquals(0.32f, low, 0.001f)
        assertEquals(0.70f, stable, 0.001f)
        assertEquals(stable, LiveConverter.nextHopSec(stable, 100f, stable, 1f), 0.001f)
        assertEquals(1f, LiveConverter.nextHopSec(stable, 800f, stable, 1f), 0.001f)
        assertEquals(stable, LiveConverter.nextHopSec(1f, 200f, stable, 1f), 0.001f)
    }

    @Test
    fun hopStatsRingEvictsOldest() {
        val s = HopStats(window = 3)
        s.add(900); s.add(100); s.add(100)
        assertEquals(900L, s.maxMs)
        s.add(110) //淘汰900 → 窗口=[100,100,110]
        assertEquals(103L, s.avgMs)   //310/3
        assertEquals(110L, s.maxMs)   //峰值已回落
    }

    // ==== round417: stitchHop 重叠请求拼接 (实时链每跳咔哒的结构正解回归) ====

    /**
     * 内容位置编码全链回归: 4 跳 (seg_k[i]=(k·hop+i)/1000, 两次渲染重叠区相同) 拼接后
     * 必须是【每个内容样本恰播一次的连续斜坡】。旧实现 (fade 混相隔 fadeLen 的不同内容 +
     * 边界倒退 fadeLen) 在此断言下必炸 — 真实音频上就是每跳 8.6×背景的咔哒。
     */
    @Test
    fun stitchHopOverlapKeepsContentContinuous() {
        val hop = 8
        val fade = 3
        val stitched = ArrayList<Float>()
        var held = FloatArray(0)
        for (k in 0..3) {
            val a = k * hop
            val seg = FloatArray(hop + fade) { i -> (a + i) / 1000f }
            val play = LiveConverter.stitchHop(held, seg, fade, hop)
            assertEquals("hop $k 净播长应=hop", hop, play.size)
            stitched.addAll(play.toList())
            held = seg.copyOfRange(seg.size - fade, seg.size)
        }
        assertEquals(hop * 4, stitched.size)
        for (i in stitched.indices) {
            assertEquals("内容位置 $i 不得重复/倒退", i / 1000f, stitched[i], 1e-6f)
        }
    }

    /** 首跳 (held 空) 直出 seg 头 hop, 尾 fade 递延给下一跳混 */
    @Test
    fun stitchHopFirstHopWithEmptyHeldTakesSegHead() {
        val hop = 5
        val fade = 2
        val seg = FloatArray(hop + fade) { it.toFloat() }
        val play = LiveConverter.stitchHop(FloatArray(0), seg, fade, hop)
        assertEquals(hop, play.size)
        for (i in 0 until hop) assertEquals(seg[i], play[i], 0f)
    }

    /** 重叠区两渲染不同时 (上下文差异): 头 fade 线性混 (首=held末=seg), 其后本渲染直出 */
    @Test
    fun stitchHopBlendsDifferingOverlapRenders() {
        val hop = 8
        val fade = 4
        val held = FloatArray(fade) { 1f }
        val seg = FloatArray(hop + fade) { 0f }
        val play = LiveConverter.stitchHop(held, seg, fade, hop)
        assertEquals(hop, play.size)
        assertEquals(1f, play[0], 1e-6f)          // 首=held (消台阶)
        assertEquals(0f, play[fade - 1], 1e-6f)   // 末=seg
        for (i in fade until hop) assertEquals(0f, play[i], 1e-6f)
    }

    // ==== round420: matchGain 跨渲染增益匹配 (跳界响度台阶回归) ====

    /** 同内容两渲染增益不同时 (实测中位 1.29×/p10-p90 0.05-43×): 本跳整体对齐上一跳电平 */
    @Test
    fun matchGainMatchesRenderLevels() {
        val fade = 8
        val held = FloatArray(fade) { 2f }
        val seg = FloatArray(16) { 1f }
        val g = LiveConverter.matchGain(held, seg, fade)
        for (i in seg.indices) assertEquals("样本 $i 应被对齐到 held 电平", 2f, g[i], 1e-5f)
    }

    /** 极端比 (弱音/静音邻接) 防过度放大: gain clamp 2× */
    @Test
    fun matchGainClampsExtremeRatios() {
        val fade = 8
        val held = FloatArray(fade) { 1f }
        val seg = FloatArray(16) { 0.05f }
        val g = LiveConverter.matchGain(held, seg, fade)
        assertEquals("极端比应钳到 2×", 0.1f, g[0], 1e-5f)
    }

    /** fade 过短估计不稳 (<8 样本) → 原样返回 */
    @Test
    fun matchGainShortFadeUnchanged() {
        val held = FloatArray(4) { 3f }
        val seg = FloatArray(12) { 1f }
        val g = LiveConverter.matchGain(held, seg, 4)
        for (i in seg.indices) assertEquals(seg[i], g[i], 0f)
    }

    /**
     * 增益匹配 + 重叠拼接 全链回归: 4 跳同一内容斜坡但【渲染增益交替 1.0/0.5】—
     * 无增益匹配时奇数跳整跳低一半 (=跳界响度台阶); 有匹配时拼接必须仍为连续斜坡。
     * (heldTail 取 matchGain 返回值的尾段 = 电平参照链一致)
     */
    @Test
    fun matchGainPlusStitchKeepsContentContinuous() {
        val hop = 16
        val fade = 8
        val stitched = ArrayList<Float>()
        var held = FloatArray(0)
        for (k in 0..3) {
            val renderGain = if (k % 2 == 0) 1.0f else 0.5f
            val a = k * hop
            val seg = FloatArray(hop + fade) { i -> (a + i) / 1000f * renderGain }
            val g = LiveConverter.matchGain(held, seg, fade)
            val play = LiveConverter.stitchHop(held, g, fade, hop)
            assertEquals("hop $k 净播长应=hop", hop, play.size)
            stitched.addAll(play.toList())
            held = g.copyOfRange(g.size - fade, g.size)
        }
        assertEquals(hop * 4, stitched.size)
        for (i in stitched.indices) {
            assertEquals("内容位置 $i 增益链断/台阶", i / 1000f, stitched[i], 2e-6f)
        }
    }
}
