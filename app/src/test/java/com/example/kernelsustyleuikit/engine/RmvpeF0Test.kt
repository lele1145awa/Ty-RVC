package com.example.kernelsustyleuikit.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * rmvpe f0 (round426) — 官方口径逐式锁定:
 * mel 基底/质心解码与 python 金标准逐值对照 (librosa.filters.mel(htk=True) + to_local_average_cents),
 * e2e (tools\Models\rmvpe.onnx 就位时): 纯音/噪声/变调契约。
 */
class RmvpeF0Test {

    private fun argmax(v: FloatArray): Int {
        var b = 0
        for (i in v.indices) if (v[i] > v[b]) b = i
        return b
    }

    /** python 金标准: librosa.filters.mel(sr=16000, n_fft=1024, n_mels=128, fmin=30, fmax=8000, htk=True) */
    @Test
    fun melBasisGolden() {
        val w = RmvpeF0Extractor.htkMelBasis()
        assertEquals(128, w.size)
        assertEquals(513, w[0].size)
        assertEquals(0f, w[0][0], 0f)
        assertEquals(0.00617564f, w[0][2], 1e-6f)
        assertEquals(0.05678504f, w[0][3], 1e-6f)
        // slaney 面积归一 → 行和逐行锁定
        assertEquals(0.062961f, w[0].sum(), 1e-4f)
        assertEquals(0.063307f, w[1].sum(), 1e-4f)
        assertEquals(0.064416f, w[64].sum(), 1e-4f)
        assertEquals(0.063864f, w[127].sum(), 1e-4f)
        // 行峰 bin (HTK 轴)
        assertEquals(3, argmax(w[0]))
        assertEquals(4, argmax(w[1]))
        assertEquals(118, argmax(w[64]))
        assertEquals(501, argmax(w[127]))
    }

    /** python 金标准: to_local_average_cents (argmax±4 质心, thred=0.03, f0=10·2^(cents/1200)) */
    @Test
    fun decodeGolden() {
        val a = FloatArray(360)
        a[100] = 1f
        assertEquals(100.6412f, RmvpeF0Extractor.decodeSalienceRow(a, 0.03f), 0.01f)
        val b = FloatArray(360)
        b[200] = 0.5f
        b[201] = 0.25f
        assertEquals(320.7487f, RmvpeF0Extractor.decodeSalienceRow(b, 0.03f), 0.01f)
        val c = FloatArray(360)
        c[10] = 0.02f
        assertEquals(0f, RmvpeF0Extractor.decodeSalienceRow(c, 0.03f), 0f) // 阈下 → 未浊音
        val d = FloatArray(360)
        d[0] = 1f
        assertEquals(31.7f, RmvpeF0Extractor.decodeSalienceRow(d, 0.03f), 0.01f) // 边缘补零质心
    }

    @Test
    fun reflectPadMatchesNumpySemantics() {
        // numpy.pad([1,2,3,4], (2,2), 'reflect') = [3,2,1,2,3,4,3,2]
        val x = floatArrayOf(1f, 2f, 3f, 4f)
        assertArrayEquals(floatArrayOf(3f, 2f, 1f, 2f, 3f, 4f, 3f, 2f), RmvpeF0Extractor.reflectPad(x, 2, 2), 0f)
    }

    @Test
    fun fftMatchesNaiveDft() {
        val n = 1024
        val re = DoubleArray(n) { sin(2.0 * PI * 7 * it / n) + 0.3 * sin(2.0 * PI * 31 * it / n) }
        val im = DoubleArray(n)
        val re2 = re.copyOf()
        val im2 = im.copyOf()
        RmvpeF0Extractor.fft(re, im)
        for (k in intArrayOf(0, 7, 31, 100, 512, 1023)) {
            var sr = 0.0
            var si = 0.0
            for (t in 0 until n) {
                val ang = -2.0 * PI * k * t / n
                sr += re2[t] * cos(ang) - im2[t] * sin(ang)
                si += re2[t] * sin(ang) + im2[t] * cos(ang)
            }
            assertEquals("re[$k]", sr, re[k], 1e-6)
            assertEquals("im[$k]", si, im[k], 1e-6)
        }
    }

    @Test
    fun logMelContract() {
        val n = 16000 * 2
        val x = FloatArray(n) { (0.4 * sin(2.0 * PI * 220.0 * it / 16000)).toFloat() }
        val mel = RmvpeF0Extractor.logMel(x)
        assertEquals(128, mel.size)
        assertEquals(1 + n / 160, mel[0].size) // T = 1 + n/160 (torch.stft center 语义)
        // 220Hz → HTK mel 308.4 → 峰行 ≈ 13 (linspace 21.9..2834.2 / 130)
        val mid = mel[0].size / 2
        val col = FloatArray(128) { mel[it][mid] }
        val pk = argmax(col)
        assertTrue("peak row=$pk", pk in 10..17)
    }

    private val rmvpeModel = File("C:/Users/Administrator/Desktop/Ty_RVC/tools/Models/rmvpe.onnx")

    @Test
    fun e2ePureToneKeyShiftAndNoise() {
        assumeTrue("rmvpe.onnx 未就位 (tools/Models)", rmvpeModel.exists())
        val ext = RmvpeF0Extractor(rmvpeModel.absolutePath)
        try {
            val n = 16000 * 3
            val tone = FloatArray(n) { (0.4 * sin(2.0 * PI * 220.0 * it / 16000)).toFloat() }
            val r = ext.extract(tone)
            assertEquals(n / 160, r.cont.size) // 帧数契约: pcm/160
            val med = r.cont.sorted()[r.cont.size / 2]
            assertEquals(220.0f, med, 4f) // PC 纯音校准 ±0.2% + 质心散布

            val up = ext.extract(tone, f0UpKey = 12) // +12 半音 = ×2 (pipeline 语义)
            val medUp = up.cont.sorted()[up.cont.size / 2]
            assertEquals(440.0f, medUp, 8f)

            val rng = java.util.Random(7)
            val noise = FloatArray(n) { (rng.nextGaussian() * 0.1).toFloat() }
            val rn = ext.extract(noise)
            val voiced = rn.cont.count { it > 0f }
            assertTrue("噪声帧误浊音 $voiced/${rn.cont.size}", voiced <= rn.cont.size / 20) // ≥95% 未浊音
        } finally {
            ext.close()
        }
    }
}
