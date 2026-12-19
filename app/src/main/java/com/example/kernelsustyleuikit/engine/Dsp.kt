package com.example.kernelsustyleuikit.engine

/**
 * 引擎 DSP: 多相 windowed-sinc 抗混叠重采样 / 48Hz 高通 (scipy butter+filtfilt 等价) / 反射 pad。
 * 高通系数由 scipy.signal.butter(N=5, Wn=48, btype="high", fs=16000) 生成 (2026-12-07)。
 */
object Dsp {

    // scipy butter(5, 48Hz, high, fs=16000) 系数 (b, a[0]=1)
    private val HIGHPASS_B = doubleArrayOf(
        0.969960645184, -4.849803225919, 9.699606451838,
        -9.699606451838, 4.849803225919, -0.969960645184
    )
    private val HIGHPASS_A = doubleArrayOf(
        1.0, -4.939001819168, 9.75786352674,
        -9.639544849413, 4.761506797356, -0.940823653205
    )

    /**
     * scipy.signal.lfilter_zi(b, a) 预计算初值 — 与上面固定系数配套, 勿用于其它系数。
     * (2026-12-07 由 scipy 生成)
     */
    private val HIGHPASS_ZI = doubleArrayOf(
        -0.969960693246, 3.87984277005, -5.819764150767, 3.879842764363, -0.969960690402
    )

    /**
     * 多相 windowed-sinc 重采样 (替换旧线性插值 — 线性降采样无抗混叠, >Nyquist 能量会折叠进语音带)。
     * out/in 约简为 L/M; h[n]=sinc(2fc·(n−S)/fsUp)·Kaiser(α=6,≈−66dB), 再按 Σh=L 归一
     * (→ 每个多相分支和=1 → 直流增益1; 上采样分支上 h[Lu]=δ → 整数倍率采样点精确保留)。
     * S=10×max(L,M) (与 scipy resample_poly 同量级 taps)。
     * 基准: DspTest.resampleAntiAliasRejectsOutOfBandTone / resampleKeepsInBandSineAt44k1。
     */
    fun resample(input: FloatArray, inRate: Int, outRate: Int): FloatArray {
        if (inRate == outRate || input.isEmpty() || inRate <= 0 || outRate <= 0) return input
        val outLen = ((input.size.toLong() * outRate) / inRate).toInt().coerceAtLeast(1)
        val g = gcd(outRate, inRate)
        val L = outRate / g
        val M = inRate / g
        val fsUp = inRate.toDouble() * L
        val fc = minOf(inRate, outRate) / 2.0
        val side = (10 * maxOf(L, M)).coerceAtLeast(16)
        val taps = 2 * side + 1
        val alpha = 6.0
        val i0Alpha = besselI0(alpha)
        val h = DoubleArray(taps)
        var sum = 0.0
        for (n in 0 until taps) {
            val t = n - side
            val arg = 2.0 * fc * t / fsUp
            val sinc = if (t == 0) 1.0 else kotlin.math.sin(kotlin.math.PI * arg) / (kotlin.math.PI * arg)
            val r = t.toDouble() / side
            val w = besselI0(alpha * kotlin.math.sqrt(maxOf(0.0, 1.0 - r * r))) / i0Alpha
            h[n] = sinc * w
            sum += h[n]
        }
        val gain = L / sum
        for (n in 0 until taps) h[n] *= gain

        // out[i] = Σ_t h[iM − tL]·x[t]  (j=iM−tL ∈[0,taps); t从 floor(iM/L) 递减, 至多 taps/L 项)
        // +side: 对称窗sinc的群延迟=side(在fsUp上) → 时域对齐补偿 (否则整条链平移 side/M 输出采样)
        val out = FloatArray(outLen)
        for (i in 0 until outLen) {
            val base = i.toLong() * M + side
            var t = (base / L).toInt()
            var j = (base - t.toLong() * L).toInt() // ∈[0,L)
            var acc = 0.0
            while (t >= 0 && j < taps) {
                if (t < input.size) acc += h[j] * input[t]
                t--
                j += L
            }
            out[i] = acc.toFloat()
        }
        return out
    }

    private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

    /** 修正贝塞尔函数 I0 (Kaiser 窗) */
    private fun besselI0(x: Double): Double {
        var sum = 1.0
        var term = 1.0
        val halfSq = x * x / 4.0
        var k = 1
        while (k < 40) {
            term *= halfSq / (k * k)
            sum += term
            if (term < 1e-16 * sum) break
            k++
        }
        return sum
    }

    /** 48Hz 高通 + filtfilt (零相位), 16kHz 输入 (pipeline 预处理等价) */
    fun highpass48(samples: FloatArray): FloatArray {
        if (samples.isEmpty()) return samples
        val d = DoubleArray(samples.size) { samples[it].toDouble() }
        val y = highpass48(d)
        return FloatArray(y.size) { y[it].toFloat() }
    }

    /** double 版 (测试与精度用) */
    fun highpass48(samples: DoubleArray): DoubleArray {
        if (samples.isEmpty()) return samples
        return filtfiltHighpass(samples)
    }

    /**
     * scipy.signal.filtfilt(b, a, x, padtype='odd') 等价实现
     * (2026-12-07 与 scipy 逐点对照: 完整管线差 ≤5e-09):
     *  edge = 3*max(len a, len b) = 18 → odd 扩展 → zi 稳态初值前后向 lfilter → 去边。
     * 注意: zi 与本文件固定系数配套; a[0]=1 (butter 输出已归一), 无需再除。
     */
    private fun filtfiltHighpass(x: DoubleArray): DoubleArray {
        val n = x.size
        val edge = 3 * maxOf(HIGHPASS_B.size, HIGHPASS_A.size)
        if (n <= edge) return x.copyOf()

        // odd 扩展: 前 = 2*x[0] - x[edge..1], 后 = 2*x[n-1] - x[n-2..n-1-edge]
        val ext = DoubleArray(edge + n + edge)
        for (i in 0 until edge) {
            ext[i] = 2.0 * x[0] - x[edge - i]
            ext[edge + n + i] = 2.0 * x[n - 1] - x[n - 2 - i]
        }
        for (i in 0 until n) ext[edge + i] = x[i]

        val forward = lfilter(HIGHPASS_B, HIGHPASS_A, ext, scaleZi(ext[0]))
        val backwardIn = forward.reversedArray()
        val backward = lfilter(HIGHPASS_B, HIGHPASS_A, backwardIn, scaleZi(forward[n + 2 * edge - 1]))
            .reversedArray()
        return DoubleArray(n) { backward[edge + it] }
    }

    private fun scaleZi(k: Double): DoubleArray =
        DoubleArray(HIGHPASS_ZI.size) { HIGHPASS_ZI[it] * k }

    /** Direct Form II Transposed (scipy lfilter zi 语义: delay 初值) */
    private fun lfilter(b: DoubleArray, a: DoubleArray, x: DoubleArray, zi: DoubleArray): DoubleArray {
        val n = x.size
        val order = b.size - 1
        val y = DoubleArray(n)
        if (order <= 0) {
            for (i in 0 until n) y[i] = b[0] * x[i]
            return y
        }
        val delay = zi.copyOf()
        for (i in 0 until n) {
            val xi = x[i]
            val yi = b[0] * xi + delay[0]
            y[i] = yi
            for (j in 0 until order - 1) {
                delay[j] = b[j + 1] * xi - a[j + 1] * yi + delay[j + 1]
            }
            delay[order - 1] = b[order] * xi - a[order] * yi
        }
        return y
    }

    /**
     * 反射 pad (等价 np.pad(mode="reflect"), 不含边界点)。
     * 统一映射: 位置 t → p = t mod 2(n-1); p ≥ n → 2(n-1)-p。
     */
    fun reflectPad(input: FloatArray, pre: Int, post: Int): FloatArray {
        val n = input.size
        if (n == 0 || (pre <= 0 && post <= 0)) return input
        if (n == 1) return FloatArray(pre + n + post) { input[0] }
        val period = 2 * (n - 1)
        val out = FloatArray(pre + n + post)
        input.copyInto(out, pre)
        for (i in 0 until pre) {
            var p = (i - pre) % period
            if (p < 0) p += period
            if (p >= n) p = period - p
            out[i] = input[p]
        }
        for (i in 0 until post) {
            var p = (n + i) % period
            if (p >= n) p = period - p
            out[pre + n + i] = input[p]
        }
        return out
    }

    /** 50Hz→100Hz 最近邻 ×2 (torch F.interpolate 默认 mode="nearest" = 帧复制) */
    fun upsampleNearest2(feats: Array<FloatArray>): Array<FloatArray> {
        if (feats.isEmpty()) return feats
        return Array(feats.size * 2) { i -> feats[i / 2] }
    }

    /**
     * round424: 输出响度包络跟随输入 (参考管线 infer/vc/pipeline.py change_rms 逐式移植):
     *   rms1/rms2 = 1s 窗 / 0.5s 跳的 RMS 包络 (librosa.feature.rms 同参), 线性插值到样本轴,
     *   rms2 钳 ≥1e-6, 输出 *= (rms1/rms2)^(1-rate)。
     * rate = 输出自身包络的保留占比 (WebUI rms_mix_rate 默认 0.25 → 75% 跟随输入)。
     * 参考语义只在【批量转换】路径生效 (rate=0 时不变); 实时路径逐跳另行处理。
     * 动机: 无此项时输出响度动态=模型自身 (块率起伏/波浪感 = 用户"颤/滚"听感的直接嫌疑);
     * 跟随后输出动态=说话人自然起伏。
     */
    fun changeRms(input: FloatArray, inputSr: Int, output: FloatArray, outputSr: Int, rate: Float): FloatArray {
        if (output.isEmpty()) return output
        if (rate <= 0f) return output
        if (rate >= 1f) return output
        fun envelope(x: FloatArray, sr: Int): DoubleArray {
            val hop = (sr / 2).coerceAtLeast(1) // 0.5s 一个点
            val frame = hop * 2 // 1s 窗
            val n = if (x.isEmpty()) 0 else ((x.size - 1) / hop + 1).coerceAtLeast(1)
            return DoubleArray(n) { k ->
                val s = k * hop
                val e = minOf(x.size, s + frame)
                var acc = 0.0
                for (i in s until e) acc += x[i].toDouble() * x[i]
                kotlin.math.sqrt(acc / maxOf(1, e - s))
            }
        }
        val e1 = envelope(input, inputSr)
        val e2 = envelope(output, outputSr)
        if (e1.isEmpty() || e2.isEmpty()) return output
        // 线性插值到样本轴 (torch F.interpolate mode="linear" 同义)
        fun sampleAt(env: DoubleArray, t: Double): Double {
            if (env.size == 1) return env[0]
            val p = (t * (env.size - 1)).coerceIn(0.0, (env.size - 1).toDouble())
            val i = p.toInt()
            val f = p - i
            return if (i >= env.size - 1) env[env.size - 1] else env[i] * (1 - f) + env[i + 1] * f
        }
        val inv = 1.0 - rate
        val out = output.copyOf()
        val last = out.size - 1
        for (i in out.indices) {
            val t = if (last <= 0) 0.0 else i.toDouble() / last
            val r1 = sampleAt(e1, t)
            val r2 = maxOf(sampleAt(e2, t), 1e-6)
            out[i] = (out[i] * Math.pow(r1 / r2, inv)).toFloat()
        }
        return out
    }
}
