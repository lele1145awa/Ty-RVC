package com.example.kernelsustyleuikit.engine

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * 基频提供者 (round426): 可插拔 f0 源 — 官方 rmvpe (金标准) / 内置 YIN 回退。
 *
 * 背景 (round425 音调翻转攻坚): YIN 管线 (F0Extractor) 在真录音上偶发声调翻转/压平
 * ("二→而" 族, 降调被拉平成平/升调), 真值裁决 (Viterbi-YIN 自身有 485Hz 簇噪声) 指向
 * 信号法 f0 提取本身。RVC 官方 (rvc_src/infer/vc/pipeline.py get_f0) 的高标准解法就是
 * rmvpe 神经网络 (thred=0.03), 本实现逐式对齐官方 RMVPE 前后处理:
 *   mel: librosa.filters.mel(sr=16k, n_fft=1024, n_mels=128, fmin=30, fmax=8000, htk=True)
 *        (HTK 频率轴 + slaney 面积归一) @ |STFT| (hann 1024/160, center=True reflect pad),
 *        log = ln(clamp(mel, 1e-5))  ← torch.log 自然对数
 *   图输入 [1,128,T]: 时间维 reflect pad 到 32 倍数 (mel2hidden 语义)
 *   解码 to_local_average_cents: argmax ±4 bin 加权质心
 *        cents_mapping = 20*arange(360)+1997.3794084376191 (两端各补 4 个零),
 *        max(salience) ≤ thred → 未浊音; f0 = 10·2^(cents/1200)
 *   之后与 pipeline 一致: 未浊音 np.interp → f0 *= 2^(key/12) → mel 量化 coarse。
 *
 * 纯音校准 (PC, rmvpe.onnx): 110→111.95 / 220→220.24 / 440→439.70 / 880→878.76 Hz。
 */
interface F0Provider {
    /** @return 帧数 = pcm16k.size/160 的 f0 (cont=Hz, coarse=mel 量化 1..255), 与 F0Extractor 契约一致 */
    fun extract(pcm16k: FloatArray, f0UpKey: Int = 0): F0Extractor.F0Result

    fun close() {}
}

/** 内置 YIN 提取器包装 (无 rmvpe 模型时的回退路径) */
object YinF0Provider : F0Provider {
    override fun extract(pcm16k: FloatArray, f0UpKey: Int): F0Extractor.F0Result =
        F0Extractor.extract(pcm16k, f0UpKey)
}

/**
 * rmvpe ONNX f0 提取器 (官方口径, CPU 数值可靠 — f0 是音高真值, 不随合成后端走 HTP)。
 * 模型文件为标准 rmvpe.onnx (E2E/DeepUnet, 输入 [1,128,time], 输出 [1,time,360] Sigmoid)。
 */
class RmvpeF0Extractor(
    modelPath: String,
    private val threshold: Float = 0.03f, // 官方 infer_from_audio(thred=0.03)
    private val cpuThreads: Int = 0,      // round520: 0=自动(核心数 2-8), 1..8 强制
) : F0Provider {

    private val env = OrtEnvironment.getEnvironment()
    // round442 (目标③ 内存压力下药 #2): 与 Hubert 同款惰性会话 — rmvpe 不再常驻到 finally
    private val sessionLazy = lazy {
        val opts = OrtSession.SessionOptions()
        // 与 HubertOnnxFeatureExtractor 同策略: ORT 默认单线程 → ARM 多核闲置
        opts.setIntraOpNumThreads(
            if (cpuThreads > 0) cpuThreads
            else Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
        )
        opts.setInterOpNumThreads(1)
        env.createSession(modelPath, opts)
    }
    private val session by sessionLazy

    @Volatile
    private var closed = false

    override fun extract(pcm16k: FloatArray, f0UpKey: Int): F0Extractor.F0Result {
        val pLen = pcm16k.size / F0Extractor.FRAME
        if (pLen <= 0) return F0Extractor.F0Result(IntArray(0), FloatArray(0))
        val sal = inferSalience(pcm16k) // [T][360], T ≈ pLen+1
        val f0 = FloatArray(pLen) { t -> if (t < sal.size) decodeSalienceRow(sal[t], threshold) else 0f }
        F0Extractor.interpolateUnvoiced(f0) // pipeline: uv → np.interp
        if (f0UpKey != 0) {
            val ratio = Math.pow(2.0, f0UpKey / 12.0).toFloat() // pipeline: f0 *= 2^(key/12)
            for (i in f0.indices) f0[i] *= ratio
        }
        val coarse = IntArray(pLen) { F0Extractor.melCoarse(f0[it]) }
        return F0Extractor.F0Result(coarse, f0)
    }

    override fun close() {
        if (closed) return
        closed = true
        if (!sessionLazy.isInitialized()) return
        try {
            session.close()
        } catch (_: Throwable) {
        }
    }

    // ---------- 推理: log-mel → ONNX → [T][360] ----------

    private fun inferSalience(pcm: FloatArray): Array<FloatArray> {
        val mel = logMel(pcm) // [128][T]
        val t = mel[0].size
        if (t == 0) return emptyArray()
        val tPad = (t + 31) / 32 * 32
        val buf = FloatArray(128 * tPad)
        for (m in 0 until 128) {
            val row = mel[m]
            val base = m * tPad
            // F.pad reflect (mel2hidden): 时间维镜像, 不含边缘 (短序列反复折返)
            val ext = if (tPad > t) reflectPad(row, 0, tPad - t) else row
            for (j in 0 until tPad) buf[base + j] = ext[j]
        }
        val bb = ByteBuffer.allocateDirect(buf.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        bb.put(buf)
        bb.rewind()
        OnnxTensor.createTensor(env, bb, longArrayOf(1, 128, tPad.toLong())).use { input ->
            session.run(mapOf(session.inputNames.first() to input)).use { res ->
                @Suppress("UNCHECKED_CAST")
                val out = (res[0] as OnnxTensor).value as Array<Array<FloatArray>> // [1][Tpad][360]
                val rows = out[0]
                return Array(t) { r -> rows[r] }
            }
        }
    }

    // ---------- 解码: to_local_average_cents ----------

    companion object {
        private const val NFFT = 1024
        private const val HOP = 160
        private const val BINS = NFFT / 2 + 1 // 513
        private const val NMELS = 128
        private const val NCLASS = 360
        private const val CLAMP = 1e-5
        private const val CENTS_BASE = 1997.3794084376191

        /** torch.hann_window(1024) 周期窗 = np.hanning(1025)[:-1] */
        private val HANN = DoubleArray(NFFT) { 0.5 - 0.5 * cos(2.0 * PI * it / NFFT) }

        /** librosa.filters.mel(htk=True) 基底 (稀疏三角, 每行连续非零区间) */
        val MEL: Array<FloatArray> = htkMelBasis()
        val MEL_START: IntArray
        val MEL_END: IntArray

        init {
            MEL_START = IntArray(NMELS)
            MEL_END = IntArray(NMELS)
            for (m in 0 until NMELS) {
                var s = 0
                while (s < BINS && MEL[m][s] == 0f) s++
                var e = BINS - 1
                while (e >= 0 && MEL[m][e] == 0f) e--
                MEL_START[m] = s
                MEL_END[m] = maxOf(s, e)
            }
        }

        /**
         * 官方 MelSpectrogram(128, 16000, 1024, 160, None, 30, 8000) + torch.log:
         * 1024 点 hann(周期窗) STFT, hop 160, center=True → |rfft| 幅度一次方,
         * HTK mel 基底 (slaney 归一) 投影, ln(max(·, 1e-5))。返回 [128][T], T = 1 + n/160。
         */
        internal fun logMel(pcm: FloatArray): Array<FloatArray> {
            val n = pcm.size
            val tLen = 1 + n / F0Extractor.FRAME
            val xp = reflectPad(pcm, 512, 512) // torch.stft center=True pad_mode=reflect
            val re = DoubleArray(NFFT)
            val im = DoubleArray(NFFT)
            val mag = DoubleArray(BINS)
            val out = Array(NMELS) { FloatArray(tLen) }
            for (tIdx in 0 until tLen) {
                val start = tIdx * HOP
                for (i in 0 until NFFT) {
                    re[i] = xp[start + i].toDouble() * HANN[i]
                    im[i] = 0.0
                }
                fft(re, im)
                for (j in 0 until BINS) mag[j] = sqrt(re[j] * re[j] + im[j] * im[j])
                for (m in 0 until NMELS) {
                    var acc = 0.0
                    for (j in MEL_START[m]..MEL_END[m]) acc += MEL[m][j].toDouble() * mag[j]
                    out[m][tIdx] = ln(if (acc > CLAMP) acc else CLAMP).toFloat() // torch.log
                }
            }
            return out
        }

        /** 一行 salience [360] → f0 (Hz); 未浊音/阈下 → 0 (官方 decode 语义) */
        internal fun decodeSalienceRow(sal: FloatArray, thred: Float): Float {
            var center = 0
            var maxV = Float.NEGATIVE_INFINITY
            for (b in 0 until NCLASS) {
                if (sal[b] > maxV) {
                    maxV = sal[b]
                    center = b
                }
            }
            if (maxV <= thred) return 0f
            var prod = 0.0
            var wsum = 0.0
            for (off in -4..4) {
                val b = center + off
                // cents_mapping 两端补零 + salience 补零 → 越界 bin 贡献 0
                if (b in 0 until NCLASS) {
                    val v = sal[b].toDouble()
                    prod += v * (20.0 * b + CENTS_BASE)
                    wsum += v
                }
            }
            if (wsum <= 0.0) return 0f
            return (10.0 * Math.pow(2.0, (prod / wsum) / 1200.0)).toFloat()
        }

        /**
         * librosa.filters.mel(sr=16000, n_fft=1024, n_mels=128, fmin=30, fmax=8000,
         * htk=True) 逐式: HTK mel 频率轴 (2595·log10(1+f/700)) + slaney 面积归一
         * (2/(mel_{i+2}-mel_i))。金标准见 RmvpeF0Test.melBasisGolden。
         */
        internal fun htkMelBasis(
            fmin: Double = 30.0,
            fmax: Double = 8000.0,
        ): Array<FloatArray> {
            val h2m = { f: Double -> 2595.0 * ln(1.0 + f / 700.0) / LN10 }
            val m2h = { m: Double -> 700.0 * (Math.pow(10.0, m / 2595.0) - 1.0) }
            val mLo = h2m(fmin)
            val mHi = h2m(fmax)
            val hz = DoubleArray(NMELS + 2) { m2h(mLo + (mHi - mLo) * it / (NMELS + 1)) }
            val w = Array(NMELS) { FloatArray(BINS) }
            for (m in 0 until NMELS) {
                val fd0 = hz[m + 1] - hz[m]
                val fd1 = hz[m + 2] - hz[m + 1]
                val enorm = 2.0 / (hz[m + 2] - hz[m])
                for (j in 0 until BINS) {
                    val ff = j * (16000.0 / NFFT)
                    // librosa 三角: min(-ramps[i]/fd[i], ramps[i+2]/fd[i+1])
                    //   = min((ff-hz[m])/fd0, (hz[m+2]-ff)/fd1)
                    val v = minOf((ff - hz[m]) / fd0, (hz[m + 2] - ff) / fd1)
                    if (v > 0) w[m][j] = (v * enorm).toFloat()
                }
            }
            return w
        }

        private const val LN10 = 2.302585092994046

        /** numpy 'reflect' 语义镜像 pad (不含边缘; 超界反复折返) */
        internal fun reflectPad(x: FloatArray, left: Int, right: Int): FloatArray {
            val n = x.size
            val out = FloatArray(n + left + right)
            for (i in out.indices) {
                var j = i - left
                while (j < 0 || j >= n) {
                    j = if (j < 0) -j else 2 * (n - 1) - j
                }
                out[i] = x[j]
            }
            return out
        }

        /** 迭代基-2 FFT (就地; n 为 2 的幂) */
        internal fun fft(re: DoubleArray, im: DoubleArray) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) {
                    j = j xor bit
                    bit = bit shr 1
                }
                j = j xor bit
                if (i < j) {
                    var tmp = re[i]; re[i] = re[j]; re[j] = tmp
                    tmp = im[i]; im[i] = im[j]; im[j] = tmp
                }
            }
            var len = 2
            while (len <= n) {
                val ang = -2.0 * PI / len
                val wRe = cos(ang)
                val wIm = kotlin.math.sin(ang)
                var i = 0
                while (i < n) {
                    var curRe = 1.0
                    var curIm = 0.0
                    for (k in 0 until len / 2) {
                        val uRe = re[i + k]
                        val uIm = im[i + k]
                        val vRe = re[i + k + len / 2] * curRe - im[i + k + len / 2] * curIm
                        val vIm = re[i + k + len / 2] * curIm + im[i + k + len / 2] * curRe
                        re[i + k] = uRe + vRe
                        im[i + k] = uIm + vIm
                        re[i + k + len / 2] = uRe - vRe
                        im[i + k + len / 2] = uIm - vIm
                        val nRe = curRe * wRe - curIm * wIm
                        curIm = curRe * wIm + curIm * wRe
                        curRe = nRe
                    }
                    i += len
                }
                len = len shl 1
            }
        }
    }
}

// =====================================================================
// round523 (goal②, 用户批令: FCPE 可选音高模型接入) — TorchFCPE
// (CNChTu/FCPE, MIT) bundled 模型 fcpe_c_v001 的 ONNX 导出 (导出/验证工具
// 与实测基线见 tools/fcpe/README.md)。与 README infer() 同式后处理:
// uv=(f0<f0_min) → interp → f0_max clamp; 移调 → melCoarse (F0Provider 契约)。
// 图内烘焙: mel(16k/128/1024/hop160/0-8000) + CFNaiveMelPE + local_argmax
// (argmax±4bin 期望) + threshold 0.006。
// =====================================================================

/**
 * fcpe ONNX f0 提取器 (goal②): wav(1,T,1)→f0(1,N,1) 端到端图。
 * 口径 (TorchFCPE README): threshold=0.006 / f0_min=80 / f0_max=880 / interp_uv。
 * 真实语音 A/B 基线: 浊音帧 mean_rel 0.0022%, UV 一致率 99.82%。
 */
class FcpeF0Extractor(
    modelPath: String,
    private val f0Min: Float = 80f,   // README infer(f0_min=80)
    private val f0Max: Float = 880f,  // README infer(f0_max=880)
    private val cpuThreads: Int = 0,  // round520: 0=自动(核心数 2-8), 1..8 强制
) : F0Provider {

    private val env = OrtEnvironment.getEnvironment()
    private val sessionLazy = lazy {
        val opts = OrtSession.SessionOptions()
        opts.setIntraOpNumThreads(
            if (cpuThreads > 0) cpuThreads
            else Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
        )
        opts.setInterOpNumThreads(1)
        env.createSession(modelPath, opts)
    }
    private val session by sessionLazy

    @Volatile
    private var closed = false

    override fun extract(pcm16k: FloatArray, f0UpKey: Int): F0Extractor.F0Result {
        val pLen = pcm16k.size / F0Extractor.FRAME
        if (pLen <= 0) return F0Extractor.F0Result(IntArray(0), FloatArray(0))
        val raw = inferF0(pcm16k) // [N], N ≈ pLen+1
        val f0 = FloatArray(pLen) { t -> if (t < raw.size) raw[t] else 0f }
        // README infer(): uv=(f0<f0_min) → 0; 图内 threshold 已置 0, 这里按 f0Min 复合判定
        for (i in f0.indices) if (f0[i] < f0Min) f0[i] = 0f
        F0Extractor.interpolateUnvoiced(f0) // pipeline: uv → np.interp
        for (i in f0.indices) if (f0[i] > f0Max) f0[i] = f0Max // README f0_max clamp
        if (f0UpKey != 0) {
            val ratio = Math.pow(2.0, f0UpKey / 12.0).toFloat() // pipeline: f0 *= 2^(key/12)
            for (i in f0.indices) f0[i] *= ratio
        }
        val coarse = IntArray(pLen) { F0Extractor.melCoarse(f0[it]) }
        return F0Extractor.F0Result(coarse, f0)
    }

    override fun close() {
        if (closed) return
        closed = true
        if (!sessionLazy.isInitialized()) return
        try {
            session.close()
        } catch (_: Throwable) {
        }
    }

    /** wav(1,T,1) → f0(1,N,1) — TorchFCPE README 输入约定 (B, n_sample, 1) */
    private fun inferF0(pcm: FloatArray): FloatArray {
        val bb = ByteBuffer.allocateDirect(pcm.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        bb.put(pcm)
        bb.rewind()
        OnnxTensor.createTensor(env, bb, longArrayOf(1, pcm.size.toLong(), 1)).use { input ->
            session.run(mapOf(session.inputNames.first() to input)).use { res ->
                @Suppress("UNCHECKED_CAST")
                val out = (res[0] as OnnxTensor).value as Array<Array<FloatArray>> // [1][N][1]
                val rows = out[0]
                return FloatArray(rows.size) { r -> rows[r][0] }
            }
        }
    }
}
