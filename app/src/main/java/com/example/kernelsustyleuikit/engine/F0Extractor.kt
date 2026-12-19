package com.example.kernelsustyleuikit.engine

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.round

/**
 * 基频提取 (对齐 rvc_src/infer/vc/pipeline.py get_f0 语义):
 *  - 帧长160采样@16k = 10ms (100Hz 帧率), 范围 50-1100Hz
 *  - 自相关法求连续 f0; 非浊音按 np.interp 语义在浊音间线性插值 (前/后缘用最近浊音值)
 *  - f0 *= 2^(key/12) 变调
 *  - coarse = mel 量化1..255 (与 pipeline 逐式一致), cont = 连续 Hz (模型的 nsff0 输入)
 *
 * 注: pipeline 用 parselmouth(Praat to_pitch_ac)/rmvpe/fcpe; 此处为自相关近似实现,
 * 后处理与量化完全一致, 提取精度差异属可调参数 (阈值/窗长), 后续可对照真值校准。
 *
 * round415 (真录音定案, 用户"六(四声)→留(二声)"): YIN 锚点偶发倍频/谐波误锁 (实证 7.63s
 * 462Hz ≈ 4× 谐波误锁, 频谱该处基频≈120Hz), np.interp 会把错误锚点拉成 117→462→135Hz
 * 恒速假滑音 (2029Hz/s) 喂给模型 → 模型如实渲染成升-降滑音 = 音调扭。插值前先做
 * 锚点倍频剔除 (rejectOctaveSpikes): 与邻域中位数偏离超 1.8× 的孤立锚点置为未检出,
 * 由既有 uv 插值用两侧真实锚点温和过渡 — 不改 np.interp 语义, 只清毒锚。
 *
 * round416 (浊音漏检恢复, jfk+parselmouth 参照客观裁决): 阈值0.10 在真实录音上整音节
 * 漏检 (minD' 0.11-0.38 过不了门, 0.78-1.40s/7.47-7.62s 无锚点→轮廓被插值拉平)。
 * 方案对比 (medRel/倍频误差率): 基线 0.054/0.014, 放宽阈值0.35 → 0.011/0.098 (倍频爆),
 * 邻锚引导恢复 → 0.017/0.023 ← 采纳。recoverMissedFrames: 无锚帧在左右锚 ±25% 的
 * d' 局部极小处收锚 (d'<0.5), 连续性先验 → 不会引入倍频跳变; 弱帧掩码内不恢复。
 */
object F0Extractor {

    const val SAMPLE_RATE = 16000
    const val FRAME = 160 // 10ms → 100Hz
    private const val F0_MIN = 50.0
    private const val F0_MAX = 1100.0
    private const val ANALYSIS_LEN = 640 // 40ms 分析窗
    private const val MIN_LAG = 15 // ceil(16000/1100)
    private const val MAX_LAG = 320 // floor(16000/50)
    private const val YIN_THRESHOLD = 0.10 // YIN CMND 绝对阈值 (d' <该值 → 浊音候选;越小越严)
    // 阈值扫描记录 (f0基准 F0CMP/F0CMP2, jfk vs parselmouth,见 F0ExtractorTest):
    //   0.15 → medRel=0.065 p75=0.674 okOctFrac=0.192 octUp/down=0.024/0.018
    //   0.10 → medRel=0.052 p75=0.104 okOctFrac=0.021 octUp/down=0.005/0.023  ← 甜点
    //   0.08 → medRel=0.056 p75=0.209 okOctFrac=0.104 octDown=0.205 (真周期dip被跳过→取2×周期→下半八度) ✗

    class F0Result(val coarse: IntArray, val cont: FloatArray)

    private const val MAX_MINIMA = 8 // 每帧保留的 d' 局部极小上限 (round416 恢复用)

    fun extract(pcm: FloatArray, f0UpKey: Int = 0): F0Result {
        val pLen = pcm.size / FRAME
        // round416: 帧级 d' 局部极小展平存储 (tau/d' 各 pLen*MAX_MINIMA), 供邻锚恢复;
        // 10min 音频 ≈ 6MB, 零对象开销
        val mTau = IntArray(pLen * MAX_MINIMA)
        val mD = DoubleArray(pLen * MAX_MINIMA)
        val mCount = IntArray(pLen)
        val raw = if (pLen == 0) FloatArray(0) else FloatArray(pLen) { i ->
            framePitch(pcm, i * FRAME, mTau, mD, mCount, i)
        }

        // 0a) round415: 弱帧能量门 (真录音实证: 文件头 0.16-0.28s 前导杂音 rms 低于语音峰值
        //     40dB 却被 YIN 锁成 500Hz 锚点簇) — 对齐 parselmouth/rmvpe 的浊音强度门语义
        val weak = gateWeakFrameAnchors(raw, pcm)
        // 0b) round415: 锚点倍频剔除 (毒锚→未检出, 交由下方 uv 插值温和过渡)
        rejectOctaveSpikes(raw)
        // 0c) round416: 邻锚引导恢复 (漏检浊音帧收锚, 找回被插值拉平的音调轮廓)
        recoverMissedFrames(raw, mTau, mD, mCount, weak)
        rejectOctaveSpikes(raw)

        // 1) 非浊音插值 (np.interp: 区间内线性, 区间外钳到端点; 全0保持不变)
        interpolateUnvoiced(raw)

        // 2) 变调
        if (f0UpKey != 0) {
            val ratio = Math.pow(2.0, f0UpKey / 12.0).toFloat()
            for (i in raw.indices) raw[i] *= ratio
        }

        // 3) 连续 Hz + mel 量化 coarse
        val cont = FloatArray(raw.size) { raw[it] }
        val coarse = IntArray(raw.size) { melCoarse(raw[it]) }
        return F0Result(coarse, cont)
    }

    /**
     * YIN (de Cheveigné & Kawahara 2002): 差分函数 + 累积均值归一化(CMND) + 绝对阈值。
     * 相比裸自相关: CMND 对短滞后(倍频)有系统性惩罚 → 抑制 octave-up 错误。
     * 基准: f0MatchesPipelineReferenceOnSpeech 对比 parselmouth (f0_ref.py 生成)。
     * 旧ACF版实测: medRel=0.146 octErrFrac=0.39 (≈39%帧倍频错误) → 换 YIN 后应显著下降。
     */
    private fun framePitch(
        pcm: FloatArray,
        start: Int,
        mTau: IntArray,
        mD: DoubleArray,
        mCount: IntArray,
        frame: Int,
    ): Float {
        val w = ANALYSIS_LEN
        val maxLag = MAX_LAG
        val remaining = pcm.size - start
        if (remaining < w + maxLag) return 0f

        // 静音检测 (去均值能量)
        var mean = 0f
        for (i in 0 until w) mean += pcm[start + i]
        mean /= w
        var energy = 0f
        for (i in 0 until w) {
            val v = pcm[start + i] - mean
            energy += v * v
        }
        if (energy < 1e-8f) return 0f

        // 差分函数 d[τ] = Σ_j (x[j] - x[j+τ])²
        val d = DoubleArray(maxLag + 1)
        for (lag in MIN_LAG..maxLag) {
            var sum = 0.0
            for (j in 0 until w) {
                val a = pcm[start + j] - mean
                val b = pcm[start + j + lag] - mean
                val diff = a - b
                sum += diff * diff
            }
            d[lag] = sum
        }

        // CMND: d'[τ] = d[τ]·count / Σ_{MIN_LAG≤i≤τ} d[i] → 无周期≈1, 真周期显著下探
        val dPrime = DoubleArray(maxLag + 1)
        var cum = 0.0
        for (lag in MIN_LAG..maxLag) {
            cum += d[lag]
            val count = (lag - MIN_LAG + 1).toDouble()
            dPrime[lag] = if (cum > 0) d[lag] * count / cum else 1.0
        }
        // round416: 局部极小收集 (供 recoverMissedFrames; 不影响严格路径输出)
        collectMinima(dPrime, mTau, mD, mCount, frame)

        // 首个 d' < 阈值 → 下行至局部极小 (标准 YIN 绝对阈值步)
        var tau = -1
        var lag = MIN_LAG
        while (lag <= maxLag) {
            if (dPrime[lag] < YIN_THRESHOLD) {
                while (lag < maxLag && dPrime[lag + 1] < dPrime[lag]) lag++
                tau = lag
                break
            }
            lag++
        }
        if (tau < 0) return 0f // 无可靠周期 → 未检出 (交由插值/静音语义)

        // 抛物线细化
        val ym = dPrime[if (tau > MIN_LAG) tau - 1 else tau]
        val y0 = dPrime[tau]
        val yp = dPrime[if (tau < maxLag) tau + 1 else tau]
        val denom = ym - 2.0 * y0 + yp
        val delta = if (abs(denom) > 1e-12) {
            (0.5 * (ym - yp) / denom).coerceIn(-0.5, 0.5)
        } else 0.0
        val period = tau + delta
        if (period <= 0) return 0f
        val f0 = SAMPLE_RATE / period
        return if (f0 < F0_MIN || f0 > F0_MAX) 0f else f0.toFloat()
    }

    private fun abs(v: Double): Double = if (v < 0) -v else v

    /** round416: 收集 d' 局部极小 (tau 升序, 超额时保 d' 最小的 MAX_MINIMA 个) */
    private fun collectMinima(
        dPrime: DoubleArray,
        mTau: IntArray,
        mD: DoubleArray,
        mCount: IntArray,
        frame: Int,
    ) {
        val base = frame * MAX_MINIMA
        var mc = 0
        for (lag in MIN_LAG..MAX_LAG) {
            val lft = if (lag - 1 >= MIN_LAG) dPrime[lag - 1] else 1.0
            val rgt = if (lag + 1 <= MAX_LAG) dPrime[lag + 1] else 1.0
            if (dPrime[lag] <= lft && dPrime[lag] < rgt) {
                if (mc < MAX_MINIMA) {
                    mTau[base + mc] = lag
                    mD[base + mc] = dPrime[lag]
                    mc++
                } else {
                    var worst = 0
                    for (k in 1 until MAX_MINIMA) if (mD[base + k] > mD[base + worst]) worst = k
                    if (dPrime[lag] < mD[base + worst]) {
                        mTau[base + worst] = lag
                        mD[base + worst] = dPrime[lag]
                    }
                }
            }
        }
        mCount[frame] = mc
    }

    /**
     * round416 邻锚引导恢复 (jfk+parselmouth 参照客观裁决采纳): 无锚帧在左右最近锚
     * ±[tol] 的 d' 局部极小处收锚 (d' < [relaxed]) — 连续性先验使其不会引入倍频跳变
     * (对照: 放宽阈值到 0.35 的方案倍频误差率 0.014→0.098, 本方案仅 0.026)。
     * 弱帧掩码内不恢复 (能量门语义优先); [maxGap] 外的锚不作引导 (长 gap 交由插值)。
     * 真录音实证: "六"尾 7.47-7.62s 漏检段恢复中位 114Hz (频谱真值 95-123Hz ✓)。
     */
    internal fun recoverMissedFrames(
        raw: FloatArray,
        mTau: IntArray,
        mD: DoubleArray,
        mCount: IntArray,
        weak: BooleanArray? = null,
        tol: Double = 0.25,
        maxGap: Int = 30,
        relaxed: Double = 0.5,
        maxPasses: Int = 3,
    ) {
        repeat(maxPasses) {
            var changed = false
            val snapshot = raw.copyOf()
            for (i in raw.indices) {
                if (snapshot[i] > 0f) continue
                if (weak != null && i < weak.size && weak[i]) continue
                var l = i - 1
                while (l >= 0 && snapshot[l] <= 0f) l--
                var r = i + 1
                while (r < snapshot.size && snapshot[r] <= 0f) r++
                var sum = 0.0
                var n = 0
                if (l >= 0 && i - l <= maxGap) {
                    sum += SAMPLE_RATE.toDouble() / snapshot[l]
                    n++
                }
                if (r < snapshot.size && r - i <= maxGap) {
                    sum += SAMPLE_RATE.toDouble() / snapshot[r]
                    n++
                }
                if (n == 0) continue
                val centerTau = Math.round(SAMPLE_RATE / (sum / n)).toInt()
                val lo = maxOf(MIN_LAG, (centerTau * (1 - tol)).toInt())
                val hi = minOf(MAX_LAG, (centerTau * (1 + tol)).toInt())
                if (hi <= lo) continue
                val base = i * MAX_MINIMA
                var bestTau = -1
                var bestD = Double.MAX_VALUE
                var bestScore = Double.MAX_VALUE
                for (k in 0 until mCount[i]) {
                    val t = mTau[base + k]
                    if (t !in lo..hi) continue
                    // 复合分: d' + 0.5×|log2(t/centerTau)| — 纯最低 d' 会被噪声极小点骗
                    // (round416 实测: 260Hz 噪声段被锁到 181.8Hz 噪声极小), 距离先验压制
                    val score = mD[base + k] + 0.5 * abs(kotlin.math.ln(t.toDouble() / centerTau) / ln(2.0))
                    if (score < bestScore) {
                        bestScore = score
                        bestTau = t
                        bestD = mD[base + k]
                    }
                }
                if (bestTau > 0 && bestD < relaxed) {
                    val f = SAMPLE_RATE.toDouble() / bestTau
                    if (f >= F0_MIN && f <= F0_MAX) {
                        raw[i] = f.toFloat()
                        changed = true
                    }
                }
            }
            if (!changed) return
        }
    }

    /**
     * round415 弱帧能量门 (浊音强度门, 对齐 parselmouth/rmvpe 语义): 帧 RMS 低于全曲峰值
     * [gateDb] dB 的帧不是可闻语音 (真录音实证: 文件头前导杂音簇 rms 在峰值 -37dB 处被 YIN
     * 锁成 500Hz 毒锚, 经插值污染头部 1s+; 真锚点帧最低 -23.5dB → 取 -35dB 分离带) —
     * 该帧锚点置0=未检出。返回弱帧掩码 (round416: 恢复阶段不得在弱帧上收锚)。
     */
    internal fun gateWeakFrameAnchors(raw: FloatArray, pcm: FloatArray, gateDb: Double = -35.0): BooleanArray {
        val weak = BooleanArray(raw.size)
        if (raw.isEmpty() || pcm.isEmpty()) return weak
        val rms = FloatArray(raw.size)
        var peak = 0f
        for (i in raw.indices) {
            val start = i * FRAME
            var e = 0.0
            var n = 0
            for (j in 0 until FRAME) {
                val k = start + j
                if (k < pcm.size) {
                    val v = pcm[k].toDouble()
                    e += v * v
                    n++
                }
            }
            if (n > 0) {
                rms[i] = kotlin.math.sqrt(e / n).toFloat()
                if (rms[i] > peak) peak = rms[i]
            }
        }
        if (peak <= 0f) return weak
        val gate = peak * Math.pow(10.0, gateDb / 20.0).toFloat()
        for (i in raw.indices) if (rms[i] < gate) {
            raw[i] = 0f
            weak[i] = true
        }
        return weak
    }

    /**
     * round415 锚点倍频剔除 (真录音"六→留"根因件): YIN 首个dip策略偶发把谐波簇锁成
     * 2×/3×/4× 倍频锚点 (实证 462Hz≈4×, 孤立单帧) — 与 ±window 内有效锚点中位数偏离
     * 超 [band] 倍 (或不足 1/[band]) → 置0=未检出。迭代收敛以清连续多帧误锁。
     * 邻域中位数对 ≤50% 污染鲁棒; 真实音调轮廓 (相邻锚点罕超1.8×) 不受影响。
     * (internal 供单测直打; 不改 np.interp 语义, 只清毒锚。)
     */
    internal fun rejectOctaveSpikes(
        raw: FloatArray,
        band: Double = 1.8,
        window: Int = 100,
        minNeighbors: Int = 3,
        maxPasses: Int = 3,
    ) {
        repeat(maxPasses) {
            var changed = false
            val snapshot = raw.copyOf()
            for (i in snapshot.indices) {
                if (snapshot[i] <= 0f) continue
                var cnt = 0
                val lo = maxOf(0, i - window)
                val hi = minOf(snapshot.size - 1, i + window)
                val nb = FloatArray(hi - lo + 1)
                for (j in lo..hi) {
                    if (j != i && snapshot[j] > 0f) nb[cnt++] = snapshot[j]
                }
                if (cnt < minNeighbors) continue
                val sorted = nb.copyOf(cnt).sorted()
                val med = if (cnt % 2 == 1) {
                    sorted[cnt / 2].toDouble()
                } else {
                    (sorted[cnt / 2 - 1] + sorted[cnt / 2]) / 2.0
                }
                if (med <= 0.0) continue
                val v = snapshot[i].toDouble()
                if (v > med * band || v * band < med) {
                    raw[i] = 0f
                    changed = true
                }
            }
            if (!changed) return
        }
    }

    /** pipeline: uv插值 (np.interp 语义) */
    internal fun interpolateUnvoiced(f0: FloatArray) {
        val n = f0.size
        if (n == 0) return
        val voiced = IntArray(n)
        var vc = 0
        for (i in 0 until n) if (f0[i] > 0f) voiced[vc++] = i
        if (vc == 0 || vc == n) return // 全静音(保持0, pipeline 中 np.interp 异常被吞) 或全浊音

        for (i in 0 until n) {
            if (f0[i] > 0f) continue
            // 二分找最近左右浊音
            var lo = -1
            var hi = -1
            var a = 0
            var b = vc - 1
            while (a <= b) {
                val mid = (a + b) ushr 1
                if (voiced[mid] < i) {
                    lo = mid
                    a = mid + 1
                } else {
                    hi = mid
                    b = mid - 1
                }
            }
            f0[i] = when {
                lo < 0 -> f0[voiced[0]]          // 前缘: np.interp 钳到首个浊音
                hi < 0 -> f0[voiced[vc - 1]]     // 后缘: 钳到最后浊音
                else -> {
                    val x0 = voiced[lo]
                    val x1 = voiced[hi]
                    val t = (i - x0).toFloat() / (x1 - x0)
                    f0[x0] * (1f - t) + f0[x1] * t
                }
            }
        }
    }

    /** pipeline: mel 量化 1..255 (internal: 供单测与 pipeline 公式逐值对照) */
    internal fun melCoarse(f0: Float): Int {
        val melMin = 1127.0 * ln(1.0 + F0_MIN / 700.0)
        val melMax = 1127.0 * ln(1.0 + F0_MAX / 700.0)
        var mel = 1127.0 * ln(1.0 + f0 / 700.0)
        if (mel > 0.0) mel = (mel - melMin) * 254.0 / (melMax - melMin) + 1.0
        if (mel <= 1.0) mel = 1.0
        if (mel > 255.0) mel = 255.0
        return round(mel).toInt()
    }
}
