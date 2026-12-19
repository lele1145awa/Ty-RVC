package com.example.kernelsustyleuikit.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class F0ExtractorTest {

    @Test
    fun sine220HzIsTracked() {
        val sr = F0Extractor.SAMPLE_RATE
        val pcm = FloatArray(sr / 2) { i -> sin(2.0 * PI * 220.0 * i / sr).toFloat() } // 0.5s @220Hz
        val r = F0Extractor.extract(pcm)
        assertEquals(pcm.size / F0Extractor.FRAME, r.coarse.size)
        assertEquals(r.coarse.size, r.cont.size)
        // 中段帧稳定跟踪220Hz
        for (i in 5 until 45) {
            val f = r.cont[i]
            assertTrue("frame $i f0=$f", f in 200f..240f)
            assertTrue("frame $i coarse=${r.coarse[i]}", r.coarse[i] in 1..255)
        }
    }

    @Test
    fun silenceYieldsCoarseOneAndZeroHz() {
        val r = F0Extractor.extract(FloatArray(F0Extractor.FRAME * 20))
        assertEquals(20, r.coarse.size)
        for (c in r.coarse) assertEquals(1, c) // pipeline: 全0 → mel≤1 → 1
        for (f in r.cont) assertEquals(0f, f, 0f)
    }

    @Test
    fun leadingSilenceIsInterpolated() {
        // 0.4s 静音 + 0.6s 220Hz — 静音段按 pipeline(np.interp) 语义插值到首个浊音值
        val sr = F0Extractor.SAMPLE_RATE
        val pcm = FloatArray(sr) { i ->
            if (i < 6400) 0f else sin(2.0 * PI * 220.0 * i / sr).toFloat()
        }
        val r = F0Extractor.extract(pcm)
        assertEquals(100, r.coarse.size)
        assertTrue("cont[0]=${r.cont[0]}", r.cont[0] in 180f..260f)
        assertTrue("cont[20]=${r.cont[20]}", r.cont[20] in 180f..260f)
        // 插值区间的 coarse 一致 (都等于首个浊音帧的量化值)
        assertEquals(r.coarse[0], r.coarse[20])
        // 浊音段本身仍≈220
        assertTrue("cont[70]=${r.cont[70]}", r.cont[70] in 200f..240f)
    }

    @Test
    fun pitchShiftAppliesOctaveRatio() {
        val sr = F0Extractor.SAMPLE_RATE
        val pcm = FloatArray(sr) { i -> sin(2.0 * PI * 220.0 * i / sr).toFloat() }
        val base = F0Extractor.extract(pcm, f0UpKey = 0)
        val up1 = F0Extractor.extract(pcm, f0UpKey = 12) // +12半音 = ×2
        // 中段对比
        val b = base.cont[30]
        val u = up1.cont[30]
        assertTrue("base=$b up=$u", b in 200f..240f)
        assertEquals(b * 2f, u, 5f)
    }

    /** pipeline mel 量化公式逐值对照 (期望值由 python 参考实现预计算, 与 f0_ref.py 同式) */
    @Test
    fun melCoarseMatchesPipelineFormula() {
        val cases = floatArrayOf(0f, 49f, 50f, 55f, 110f, 220f, 230f, 440f, 880f, 1100f, 1101f)
        val expected = intArrayOf(1, 1, 1, 3, 23, 60, 63, 122, 217, 255, 255)
        for (i in cases.indices) {
            assertEquals("f0=${cases[i]}", expected[i], F0Extractor.melCoarse(cases[i]))
        }
    }

    /**
     * 与 pipeline 参考方法 (parselmouth/pm) 在真实语音上对照:
     * 参考CSV由 D:\DSH_work\f0_ref.py 生成 (双列: contHz, coarse)。
     * 断言 cont 中位相对误差 ≤0.25 (YIN 近似质量下限); coarse 一致率仅打印
     * (每桶≈3Hz 对 f0 差异过于敏感, 质量由 medRel 承担)。
     */
    @Test
    fun f0MatchesPipelineReferenceOnSpeech() {
        val refFile = File("D:/DSH_work/f0_ref.csv")
        assumeTrue("f0_ref.csv not found (run D:\\DSH_work\\f0_ref.py)", refFile.exists())
        val speech = File("D:/DSH_work/jfk.wav")
        assumeTrue("jfk.wav not found", speech.exists())

        val pcm = WavIo.read(speech.absolutePath)
        var x = Dsp.resample(pcm.samples, pcm.sampleRate, F0Extractor.SAMPLE_RATE)
        x = Dsp.highpass48(x)
        val padded = Dsp.reflectPad(x, 8000, 8000)
        val mine = F0Extractor.extract(padded)

        val rows = refFile.readLines().filter { it.isNotBlank() }.map { line ->
            val p = line.trim().split(Regex("\\s+"))
            Pair(p[0].toFloat(), p[1].toInt())
        }
        val n = minOf(mine.cont.size, rows.size)
        assertTrue("长度差过大: mine=${mine.cont.size} ref=${rows.size}", abs(mine.cont.size - rows.size) <= 2)
        assertTrue("参考帧不足 n=${rows.size}", rows.size > 1000)

        val rels = (0 until n).map { i -> abs(mine.cont[i] - rows[i].first) / (rows[i].first + 1e-3f) }.sorted()
        val medRel = rels[rels.size / 2]
        val agree = (0 until n).count { i -> abs(mine.coarse[i] - rows[i].second) <= 1 }
        val refMid = rows.map { it.first }.sorted()[n / 2]
        val mineMid = mine.cont.take(n).sorted()[n / 2]
        // 诊断: >0.4 相对误差 ≈ 倍频(octave)错误代理; 分位数定位误差分布形态
        val octErrFrac = rels.count { it > 0.4f }.toDouble() / n
        val p75Rel = rels[(rels.size * 3) / 4]
        val absHz = (0 until n).map { i -> abs(mine.cont[i] - rows[i].first) }.sorted()
        // 方向: 上倍频(mine≈2×ref) vs 下倍频(ref≈2×mine)
        val octUp = (0 until n).count { i -> mine.cont[i] / rows[i].first in 1.6f..2.5f }
        val octDown = (0 until n).count { i -> rows[i].first / mine.cont[i] in 1.6f..2.5f }
        // 参考可信域 (男声合理50-400Hz): 排除 Praat 辅音爆破伪影后的纯净指标
        val okIdx = (0 until n).filter { i -> rows[i].first in 50f..400f }
        val okRels = okIdx.map { i -> abs(mine.cont[i] - rows[i].first) / rows[i].first }.sorted()
        val okMedRel = if (okRels.isNotEmpty()) okRels[okRels.size / 2] else -1f
        val okOct = okIdx.count { i -> abs(mine.cont[i] / rows[i].first - 1f) > 0.4f }
        println(
            "F0CMP frames=$n medRel=$medRel coarseAgree±1=${agree.toDouble() / n} " +
                "mineMidHz=$mineMid refMidHz=$refMid octErrFrac=$octErrFrac p75Rel=$p75Rel " +
                "medAbsHz=${absHz[n / 2]} p90AbsHz=${absHz[(n * 9) / 10]}"
        )
        println(
            "F0CMP2 okRef=${okIdx.size} okMedRel=$okMedRel " +
                "okOctFrac=${okOct.toDouble() / maxOf(okIdx.size, 1)} " +
                "octUp=${octUp.toDouble() / n} octDown=${octDown.toDouble() / n}"
        )
        val worst = (0 until n).map { i -> i to abs(mine.cont[i] - rows[i].first) }
            .sortedByDescending { it.second }.take(10)
        println(
            "F0WORST " + worst.joinToString(" ") { (i, e) ->
                "f$i:m${"%.0f".format(mine.cont[i])}/r${"%.0f".format(rows[i].first)}"
            }
        )
        assertTrue("f0中位相对误差 $medRel 应≤0.25", medRel <= 0.25f)
    }

    /**
     * 倍频跳变率诊断 (试听判据④的归属): analyze_listen.py 量化出引擎输出跳变1.12%(8次)
     * vs praat原声0.35%(2次)。若YIN自身≈输出水平 → 跳变来自输入轨, 模型忠实渲染(无罪);
     * 若YIN≈praat → 跳变由模型引入(听感重点核)。断言YIN率<2%合理带 + 打点实测值对照。
     * 注: 引擎cont对静音段做插值(与praat零填充不同), 分母略大 → 率略被稀释, 趋势仍可比。
     */
    @Test
    fun yinOctaveJumpRateOnSpeechStaysSane() {
        val jfk = File("D:/DSH_work/jfk.wav")
        assumeTrue("jfk.wav missing", jfk.exists())
        val pcm = WavIo.read(jfk.absolutePath)
        val r = F0Extractor.extract(pcm.samples)
        var jumps = 0
        var transitions = 0
        var prev = 0f
        for (f in r.cont) {
            if (f > 0f && prev > 0f) {
                transitions++
                val ratio = abs(kotlin.math.ln(f / prev) / kotlin.math.ln(2.0))
                if (ratio > 0.9) jumps++
            }
            if (f > 0f) prev = f
        }
        assertTrue("有声帧过少: transitions=$transitions", transitions > 100)
        val rate = jumps.toDouble() / transitions
        println("[YIN-octave] jumps=$jumps transitions=$transitions rate=${"%.4f".format(rate)} (praat-ref≈0.0035, 输出≈0.0112)")
        assertTrue("YIN倍频跳变率 $rate 应<2%", rate < 0.02)
    }

    // ==== round415: 锚点倍频剔除 (真录音"六→留"根因回归) ====

    /** 孤立倍频毒锚 (实证 462Hz≈4× 谐波误锁) 必须被剔除, 周边真实锚点不受波及 */
    @Test
    fun octaveSpikeAnchorRejectedBeforeInterpolation() {
        val raw = FloatArray(40)
        raw[0] = 117f; raw[10] = 120f; raw[20] = 462f; raw[30] = 125f; raw[39] = 130f
        F0Extractor.rejectOctaveSpikes(raw)
        assertEquals("毒锚应置0", 0f, raw[20], 0f)
        assertTrue("真实锚点[10]被误删", raw[10] > 0f)
        assertTrue("真实锚点[30]被误删", raw[30] > 0f)
        assertTrue("真实锚点[0]被误删", raw[0] > 0f)
        assertTrue("真实锚点[39]被误删", raw[39] > 0f)
    }

    /** 连续多帧倍频误锁 (迭代剔除的对象) */
    @Test
    fun sustainedSpikeRunRejectedIteratively() {
        val raw = FloatArray(40)
        raw[0] = 110f; raw[5] = 115f; raw[10] = 118f
        raw[12] = 460f; raw[13] = 465f; raw[14] = 470f
        raw[25] = 120f; raw[30] = 118f; raw[35] = 112f
        F0Extractor.rejectOctaveSpikes(raw)
        assertEquals(0f, raw[12], 0f)
        assertEquals(0f, raw[13], 0f)
        assertEquals(0f, raw[14], 0f)
        assertTrue(raw[10] > 0f && raw[25] > 0f)
    }

    /** 真实音调轮廓 (锚点间渐变, 比值<1.8×) 不得被误剔 */
    @Test
    fun smoothGlideNotFalselyRejected() {
        val raw = FloatArray(30) { i -> 80f + i * (70f / 29f) } // 80→150Hz 平滑滑音
        F0Extractor.rejectOctaveSpikes(raw)
        for (i in raw.indices) assertTrue("frame $i 被误剔", raw[i] > 0f)
    }

    /**
     * round416 邻锚恢复端到端: 220Hz 干净 + 260Hz 噪声段 (SNR≈10dB → d'∈0.10-0.50, 严格
     * 阈值整段漏检) + 220Hz 干净。无恢复时中段被插值拉平成 220; 恢复后应跟踪 ≈260。
     */
    @Test
    fun missedVoicedFramesRecoveredNearNeighbors() {
        val sr = F0Extractor.SAMPLE_RATE
        val rnd = java.util.Random(7)
        val pcm = FloatArray(sr * 2)
        for (i in pcm.indices) {
            val t = i.toDouble() / sr
            val f = if (t < 0.5) 220.0 else if (t < 1.1) 260.0 else 220.0
            var v = 0.5 * sin(2.0 * PI * f * t)
            if (t >= 0.5 && t < 1.1) {
                v += 0.5 * Math.pow(10.0, -10.0 / 20.0) * rnd.nextGaussian()
            }
            pcm[i] = v.toFloat()
        }
        val r = F0Extractor.extract(pcm)
        val mid = (60 until 100).map { r.cont[it] }
        val med = mid.sorted()[mid.size / 2]
        assertTrue("中段中位=$med 应≈260 (漏检恢复), 拉平220=恢复失败", med in 250f..280f)
        val good = mid.count { it in 245f..290f }
        assertTrue("中段恢复帧 $good/40 应≥30", good >= 30)
        // 干净段不受影响
        for (i in 10 until 40) {
            val v = r.cont[i]
            assertTrue("frame $i f0=$v 应≈220", v in 200f..240f)
        }
    }

    /**
     * 弱帧能量门 (真录音文件头前导杂音 500Hz 毒锚簇的回归): 低于峰值 -40dB 的帧锚点必须清掉,
     * 语音帧锚点不受波及。
     */
    @Test
    fun weakFrameGarbageAnchorsAreGated() {
        val sr = F0Extractor.SAMPLE_RATE
        val pcm = FloatArray(sr) { i ->
            if (i < sr * 3 / 10) {
                0.001f * ((i * 31) % 17 - 8) // 微弱杂音 (rms≈0.005, 比正弦低 >40dB)
            } else {
                sin(2.0 * PI * 220.0 * i / sr).toFloat()
            }
        }
        val raw = FloatArray(pcm.size / F0Extractor.FRAME)
        for (i in 0 until 20) raw[i] = 500f // 模拟杂音段毒锚
        for (i in 40 until raw.size) raw[i] = 220f
        F0Extractor.gateWeakFrameAnchors(raw, pcm)
        for (i in 0 until 20) assertEquals("弱帧 $i 锚点应清0", 0f, raw[i], 0f)
        for (i in 40 until 60) assertTrue("语音帧 $i 被误清", raw[i] > 0f)
    }

    /** 端到端形态回归 (真录音 7.46-7.63s 实证形态): 锚点 117@0 / 462@17(毒) / 142@64,
     * 旧语义 np.interp 会拉出 20.3Hz/帧 (2029Hz/s) 假滑音; 剔锚后应为 0.4Hz/帧温和过渡。
     */
    @Test
    fun falseGlideArtifactRemovedEndToEnd() {
        val raw = FloatArray(65)
        raw[0] = 117f; raw[2] = 118f; raw[17] = 462f; raw[32] = 130f; raw[33] = 128f; raw[64] = 142f
        F0Extractor.rejectOctaveSpikes(raw)
        assertEquals("462Hz 毒锚应剔除", 0f, raw[17], 0f)
        F0Extractor.interpolateUnvoiced(raw)
        var maxStep = 0f
        for (i in 1 until raw.size) maxStep = maxOf(maxStep, abs(raw[i] - raw[i - 1]))
        assertTrue("假滑音未消除: maxStep=${maxStep}Hz/帧 (应<5)", maxStep < 5f)
        for (i in raw.indices) assertTrue("frame $i=${raw[i]} 不应超过200Hz", raw[i] < 200f)
    }
}
