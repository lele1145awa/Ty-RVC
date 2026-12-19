package com.example.kernelsustyleuikit.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class DspTest {

    @Test
    fun filtfiltMatchesScipyReference() {
        // x[n] = sin(2π·0.02n) + 0.3·cos(2π·0.005n), n∈[0,128)
        // expected = scipy.signal.filtfilt(b, a, x) — 系数与算法逐位对照
        val x = doubleArrayOf(
            0.3000000000, 0.4251852017, 0.5480979057, 0.6667931421, 0.7793880845, 0.8840917545,
            0.9792332811, 1.0632882714, 1.1349028738, 1.1929151582, 1.2363734712, 1.2645514814,
            1.2769596742, 1.2733531161, 1.2537353665, 1.2183584736, 1.1677190565, 1.1025505336,
            1.0238116204, 0.9326712782, 0.8304903506, 0.7188001778, 0.5992785255, 0.4737232081,
            0.3440238218, 0.2121320344, 0.0800308982, -0.0502963276, -0.1768973558, -0.2978815580,
            -0.4114496766, -0.5159220926, -0.6097652043, -0.6916155008, -0.7603009502, -0.8148593664,
            -0.8545534633, -0.8788823612, -0.8875893626, -0.8806658747, -0.8583514180, -0.8211297207,
            -0.7697209594, -0.7050702704, -0.6283327116, -0.5408549128, -0.4441537040, -0.3398920587,
            -0.2298527313, -0.1159100058, 0.0000000000, 0.1159100058, 0.2298527313, 0.3398920587,
            0.4441537040, 0.5408549128, 0.6283327116, 0.7050702704, 0.7697209594, 0.8211297207,
            0.8583514180, 0.8806658747, 0.8875893626, 0.8788823612, 0.8545534633, 0.8148593664,
            0.7603009502, 0.6916155008, 0.6097652043, 0.5159220926, 0.4114496766, 0.2978815580,
            0.1768973558, 0.0502963276, -0.0800308982, -0.2121320344, -0.3440238218, -0.4737232081,
            -0.5992785255, -0.7188001778, -0.8304903506, -0.9326712782, -1.0238116204, -1.1025505336,
            -1.1677190565, -1.2183584736, -1.2537353665, -1.2733531161, -1.2769596742, -1.2645514814,
            -1.2363734712, -1.1929151582, -1.1349028738, -1.0632882714, -0.9792332811, -0.8840917545,
            -0.7793880845, -0.6667931421, -0.5480979057, -0.4251852017, -0.3000000000, -0.1745187345,
            -0.0507181314, 0.0694559633, 0.1841192637, 0.2914787501, 0.3898609307, 0.4777382142,
            0.5537529772, 0.6167389468, 0.6657395614, 0.7000230200, 0.7190937827, 0.7227003407,
            0.7108391350, 0.6837545590, 0.6419350485, 0.5861053174, 0.5172148651, 0.4364229336,
            0.3450801540, 0.2447071704, 0.1369705799, 0.0236565663, -0.0933573547, -0.2121320344,
            -0.3306973653, -0.4470834468,
        )
        val expected = doubleArrayOf(
            0.4150383746, 0.5345046604, 0.6516836302, 0.7646323328, 0.8714700167, 0.9704078343,
            1.0597771027, 1.1380556746, 1.2038920030, 1.2561265211, 1.2938099991, 1.3162185900,
            1.3228653248, 1.3135078780, 1.2881524798, 1.2470539133, 1.1907115968, 1.1198618130,
            1.0354662080, 0.9386967403, 0.8309173184, 0.7136624157, 0.5886130003, 0.4575701589,
            0.3224268307, 0.1851380980, 0.0476904999, -0.0879291444, -0.2197649142, -0.3459224723,
            -0.4645987773, -0.5741103498, -0.6729196508, -0.7596591540, -0.8331527335, -0.8924340293,
            -0.9367615016, -0.9656299354, -0.9787782158, -0.9761932499, -0.9581099746, -0.9250074497,
            -0.8776010983, -0.8168312168, -0.7438479363, -0.6599928721, -0.5667777507, -0.4658603529,
            -0.3590181498, -0.2481200511, -0.1350967081, -0.0219098417, 0.0894789206, 0.1971392089,
            0.2992025823, 0.3938922256, 0.4795512020, 0.5546688159, 0.6179046709, 0.6681100422,
            0.7043462272, 0.7258995840, 0.7322930221, 0.7232937613, 0.6989172387, 0.6594271013,
            0.6053312838, 0.5373742338, 0.4565254066, 0.3639642115, 0.2610616458, 0.1493589079,
            0.0305433242, -0.0935780283, -0.2211065892, -0.3500820259, -0.4785129195, -0.6044079423,
            -0.7258070357, -0.8408120949, -0.9476166796, -1.0445342793, -1.1300246895, -1.2027180815,
            -1.2614363879, -1.3052116648, -1.3333011423, -1.3451987260, -1.3406427671, -1.3196199806,
            -1.2823654473, -1.2293587019, -1.1613159678, -1.0791786607, -0.9840983436, -0.8774183696,
            -0.7606525017, -0.6354608481, -0.5036234912, -0.3670122266, -0.2275608588, -0.0872345195,
            0.0520015038, 0.1882129416, 0.3195272236, 0.4441631848, 0.5604593288, 0.6669002009,
            0.7621404564, 0.8450262444, 0.9146135688, 0.9701833392, 1.0112528715, 1.0375836598,
            1.0491852947, 1.0463154678, 1.0294760621, 0.9994053888, 0.9570666952, 0.9036331228,
            0.8404693551, 0.7691102417, 0.6912367397, 0.6086495480, 0.5232408534, 0.4369646325,
            0.3518059785, 0.2697499365,
        )
        val got = Dsp.highpass48(x)
        assertEquals(expected.size, got.size)
        for (i in expected.indices) {
            // 自研 DF2T 与 scipy 的舍入路径差异实测 ≤5e-09, 取 1e-6 作回归护栏
            // (真正的算法错误量级在 1e-2 以上, 见 idx=0 曾差 0.22 的失败记录)
            assertEquals("idx=$i", expected[i], got[i], 1e-6)
        }
    }

    @Test
    fun resampleUpAndDown() {
        val sr = 16000
        val sine = FloatArray(sr) { i -> sin(2.0 * PI * 1000.0 * i / sr).toFloat() } // 1s @1kHz
        val up = Dsp.resample(sine, 16000, 48000)
        assertEquals(48000, up.size)
        val down = Dsp.resample(up, 48000, 16000)
        assertEquals(16000, down.size)
        var maxUp = 0f
        for (v in up) {
            val a = abs(v)
            if (a > maxUp) maxUp = a
        }
        assertTrue("maxUp=$maxUp", maxUp in 0.95f..1.05f)
        // 整数倍率采样点位置重合 → 中段应逐位接近
        var maxErr = 0f
        for (i in 8000 until 16000) {
            val d = abs(sine[i] - down[i])
            if (d > maxErr) maxErr = d
        }
        assertTrue("maxErr=$maxErr", maxErr < 0.01f)
    }

    @Test
    fun resampleAntiAliasRejectsOutOfBandTone() {
        //15kHz@48k →16k (输出Nyquist=8k): 应被抗混叠压掉; 线性插值会把它折叠成≈1kHz满幅
        val srIn = 48000
        val tone = FloatArray(srIn) { i -> sin(2.0 * PI * 15000.0 * i / srIn).toFloat() }
        val out = Dsp.resample(tone, 48000, 16000)
        assertEquals(16000, out.size)
        var peak = 0f
        for (i in out.size / 4 until 3 * out.size / 4) {
            val a = abs(out[i])
            if (a > peak) peak = a
        }
        assertTrue("混叠残留 peak=$peak 应<0.05 (线性版≈1.0)", peak < 0.05f)
    }

    @Test
    fun resampleKeepsInBandSineAt44k1() {
        //1kHz@44.1k →16k: 带内幅度保持 (非整数倍率最坏情况)
        val srIn = 44100
        val tone = FloatArray(srIn) { i -> sin(2.0 * PI * 1000.0 * i / srIn).toFloat() }
        val out = Dsp.resample(tone, 44100, 16000)
        assertEquals(16000, out.size)
        var peak = 0f
        for (i in out.size / 4 until 3 * out.size / 4) {
            val a = abs(out[i])
            if (a > peak) peak = a
        }
        assertTrue("带内幅度 peak=$peak 应≈1", peak in 0.97f..1.03f)
    }

    @Test
    fun resampleKeepsDcGain() {
        // 直流增益=1 (多相分支和归一验证):44.1k→16k 常量0.5 → 中段≈0.5
        val x = FloatArray(44100) { 0.5f }
        val out = Dsp.resample(x, 44100, 16000)
        var avg = 0.0
        for (i in out.size / 4 until 3 * out.size / 4) avg += out[i]
        avg /= (out.size / 2)
        assertTrue("dc=$avg 应≈0.5", abs(avg - 0.5) < 0.01)
    }

    @Test
    fun resample48kTo44k1KeepsInBand() {
        // 输出采样率设置含44100:48k→44.1k = L147/M160 非整数倍率路径 (gcd=300)
        val srIn = 48000
        val tone = FloatArray(srIn) { i -> sin(2.0 * PI * 1000.0 * i / srIn).toFloat() }
        val out = Dsp.resample(tone, 48000, 44100)
        assertEquals(44100, out.size)
        var peak = 0f
        for (i in out.size / 4 until 3 * out.size / 4) {
            val a = abs(out[i])
            if (a > peak) peak = a
        }
        assertTrue("带内幅度 peak=$peak 应≈1", peak in 0.97f..1.03f)
    }

    @Test
    fun reflectPadMatchesNumpy() {
        // np.pad([0,1,2,3], (2,3), 'reflect') = [2,1, 0,1,2,3, 2,1,0] (不含边界点)
        val base = floatArrayOf(0f, 1f, 2f, 3f)
        assertArrayEquals(
            floatArrayOf(2f, 1f, 0f, 1f, 2f, 3f, 2f, 1f, 0f),
            Dsp.reflectPad(base, 2, 3),
            0f
        )
        // 0..99 pad(5,7): 前缘 [5,4,3,2,1], 后缘 [98,97,96,95,94,93,92]
        val arr = FloatArray(100) { it.toFloat() }
        val p = Dsp.reflectPad(arr, 5, 7)
        assertEquals(112, p.size)
        assertEquals(5f, p[0], 0f)
        assertEquals(4f, p[1], 0f)
        assertEquals(1f, p[4], 0f)
        assertEquals(0f, p[5], 0f)   // 原起点
        assertEquals(99f, p[104], 0f) // 原终点
        assertEquals(98f, p[105], 0f)
        assertEquals(92f, p[111], 0f)
    }

    @Test
    fun upsampleNearest2DuplicatesFrames() {
        val feats = arrayOf(floatArrayOf(1f), floatArrayOf(2f))
        val up = Dsp.upsampleNearest2(feats)
        assertEquals(4, up.size)
        assertArrayEquals(floatArrayOf(1f), up[0], 0f)
        assertArrayEquals(floatArrayOf(1f), up[1], 0f)
        assertArrayEquals(floatArrayOf(2f), up[2], 0f)
        assertArrayEquals(floatArrayOf(2f), up[3], 0f)
    }
}
