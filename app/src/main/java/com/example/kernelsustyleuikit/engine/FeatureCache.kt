package com.example.kernelsustyleuikit.engine

/**
 * 实时逐跳特征复用缓存 (round367, 300ms 主杠杆之二): 相邻窗共享实音区的 50Hz 帧
 * 直接复用, 每跳只对【新增区 + 感受野边距】跑 Hubert — 产品形态 (1.0s窗/0.32s跳)
 * 实喂 32000→~9000 采样, 特征计算省 ~70%。
 *
 * 语义: 帧值随【音频内容】而非调用窗口 (内容寻址) — Hubert 近似成立 (同一段音频
 * 在相邻窗里的特征差异=注意力上下文差, 与现行逐跳不一致性同量级);
 * 确定性内容寻址提取器下与全量提取【逐位一致】(单测锁死)。
 *
 * 安全回退: 窗错位非 320 对齐 / 首尾采样匹配失败 / pad·Np·帧数变化 → 全量提取,
 * 口径与无缓存完全一致。边缘区 (未用到的 pad 区帧) 以外侧帧复制填充 — 合成的
 * 块输入窗只消费需要区, 填充帧不参与。
 */
internal class FeatureCache {

    private var prevRaw: FloatArray? = null
    private var prevFrames: Array<FloatArray>? = null
    private var prevPad = -1
    private var prevNp = -1

    /** 上一跳复用帧数 / 实喂采样数 (onStage 展示, 探针判读用) */
    var reused = 0
        private set
    var fedSamples = 0
        private set

    fun store(raw: FloatArray, pad: Int, np: Int, frames: Array<FloatArray>) {
        prevRaw = raw
        prevFrames = frames
        prevPad = pad
        prevNp = np
    }

    /** 缓存帧数 (0=未缓存) — 上下文已知才能预推 pLen/计划 */
    fun size(): Int = prevFrames?.size ?: 0

    /**
     * 尝试以缓存填满整窗 50Hz 帧 (与全量提取同形)。返回 true=成功 (out 可直接用);
     * false=调用方回退全量提取。
     * @param need50Lo..need50Hi 合成块输入窗需要的 50Hz 帧区间 (其余帧为 pad 区, 填充即可)
     */
    fun fill(
        extractor: FeatureExtractor,
        padded: FloatArray,
        raw: FloatArray,
        pad: Int,
        need50Lo: Int,
        need50Hi: Int,
    ): Array<FloatArray>? {
        val prev = prevFrames ?: return null
        val pRaw = prevRaw ?: return null
        if (prevPad != pad || prevNp != padded.size || prev.size < 2) return null
        if (need50Hi <= need50Lo) return null
        val np = padded.size
        val M = prev.size
        val H = matchShift(pRaw, raw)
        if (H <= 0 || H % 320 != 0) return null
        val shift = H / 320
        if (shift <= 0 || shift >= M) return null

        // 复用区: 帧 j 感受野 [320j, 320j+400) ⊆ 两窗共享实音区内侧 (MARGIN 距边界)
        val w = raw.size
        val lo = (pad + MARGIN + 319) / 320
        val hi = (pad + w - H - MARGIN - RECEPTIVE) / 320 + 1
        val rLo = maxOf(lo, need50Lo)
        val rHi = minOf(hi, need50Hi, M - shift)
        if (rHi - rLo < MIN_REUSE) return null

        val out = arrayOfNulls<FloatArray>(M)
        var reuseCount = 0
        for (j in rLo until rHi) {
            out[j] = prev[j + shift]
            reuseCount++
        }
        // 需要区的其余帧: 分两段子提取 (子段起点 320 对齐 + EXTRA 帧前置上下文)
        var fed = 0
        for ((a, b) in listOf(need50Lo to rLo, rHi to need50Hi)) {
            if (a >= b) continue
            val extra = minOf(EXTRA_FRAMES, a)
            val segStart = 320 * (a - extra)
            val segEnd = minOf(np, 320 * (b - 1) + RECEPTIVE)
            if (segEnd <= segStart) return null
            val sub = extractor.extract(padded.copyOfRange(segStart, segEnd))
            fed += segEnd - segStart
            val base = a - extra
            for (j in a until b) {
                val k = j - base
                out[j] = if (k in sub.indices) sub[k] else sub.lastOrNull() ?: return null
            }
        }
        // pad 区 (合成不消费): 以外侧最近的需要区帧复制填充
        val firstRef = out[need50Lo]
        val lastRef = out[need50Hi - 1] ?: firstRef
        if (firstRef == null) return null
        for (j in 0 until M) {
            if (out[j] == null) out[j] = if (j < need50Lo) firstRef else lastRef
        }
        @Suppress("UNCHECKED_CAST")
        val frames = out as Array<FloatArray>
        store(raw, pad, np, frames)
        reused = reuseCount
        fedSamples = fed
        return frames
    }

    companion object {
        private const val RECEPTIVE = 400 // Hubert 卷积感受野上界 (帧=320步长+400窗)
        private const val MARGIN = 1600 // 复用帧距共享区/窗边缘的最小距离 (滤波/反射边效应)
        private const val EXTRA_FRAMES = 10 // 子提取前置上下文 (10帧=0.2s, 注意力上下文)
        private const val MIN_REUSE = 4 // 复用不足4帧时不值得走缓存路径

        /** 跨窗位移匹配: 找最大 s 使 prev[s..] == cur[..w-s] (live 窗为环形缓冲逐位拷贝) */
        internal fun matchShift(prev: FloatArray, cur: FloatArray): Int {
            val w = minOf(prev.size, cur.size)
            if (w < 64 || prev.size != cur.size) return 0
            val last = prev[w - 1]
            var attempts = 0
            for (i in w - 1 downTo 1) {
                if (cur[i] != last) continue
                if (++attempts > 8) return 0 // 退化输入 (静音等) 的候选爆炸防护
                val s = w - 1 - i
                if (s <= 0) continue
                var ok = true
                for (k in s until w) {
                    if (prev[k] != cur[k - s]) { ok = false; break }
                }
                if (ok) return s
            }
            return 0
        }
    }
}
