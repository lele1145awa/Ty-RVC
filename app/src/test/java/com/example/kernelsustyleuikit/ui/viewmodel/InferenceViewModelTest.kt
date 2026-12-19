package com.example.kernelsustyleuikit.ui.viewmodel

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.example.kernelsustyleuikit.TemplateApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 推理设置(速度-质量五旋钮)持久化测试: 默认值与规格一致 / setter 落盘且新实例回读 /
 * 越界 index 防御回退 / 存储里的未知值不崩且 UI 索引落第一项。
 * InferenceViewModel 全同步 (无 viewModelScope) → 无需 looper idle。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TemplateApplication::class)
class InferenceViewModelTest {

    private fun prefs() =
        ApplicationProvider.getApplicationContext<TemplateApplication>()
            .getSharedPreferences("settings", Context.MODE_PRIVATE)

    @Test
    fun defaultsMatchSpec() {
        val s = InferenceViewModel().uiState.value
        assertEquals(256, s.chunkT)
        assertEquals("htp", s.backend) // round530 (用户: 默认 NPU, 不支持自动回退 CPU)
        assertEquals("", s.fp16)
        assertTrue(s.burst)
        assertEquals(0, s.outputSampleRate)
        // UI index 映射
        assertEquals(1, s.chunkTIndex)      // [128,256,512]
        assertEquals(1, s.backendIndex)     // ["cpu","htp"] — round530 默认 htp 首位后移
        assertEquals(0, s.fp16Index)        // ["","1","0"]
        assertEquals(0, s.outputSrIndex)    // [0,16000,...]
        // round520 (设置项补齐): 响度跟随/线程数/变调/边缘填充/提取后释放 默认锁
        assertEquals(0.25f, s.rmsMixRate, 1e-6f)
        assertEquals(0, s.cpuThreads)       // 0=自动
        assertEquals(12, s.f0UpKey) // round528 (用户: 默认+12)
        assertEquals(0.5f, s.padSec, 1e-6f)
        assertTrue(s.releaseExtractor)      // 默认开 (保持 round442 既有行为)
    }

    @Test
    fun settersPersistAndReloadFromDisk() {
        val vm = InferenceViewModel()
        vm.setChunkT(2)               // →512
        vm.setBackend(0)              // →cpu (round316顺序: cpu在首位)
        vm.setFp16(2)                 // →"0"
        vm.setBurst(false)
        vm.setOutputSampleRate(3)     // →44100
        // round520 新设置项
        vm.setRmsMixRate(0.5f)
        vm.setCpuThreads(4)
        vm.setF0UpKey(12)
        vm.setPadSec(0.8f)
        vm.setReleaseExtractor(false)

        // 直接查底层 SharedPreferences (证明真落盘)
        val p = prefs()
        assertEquals(512, p.getInt("infer_chunk_t", -1))
        assertEquals("cpu", p.getString("infer_backend", null))
        assertEquals("0", p.getString("infer_fp16", null))
        assertFalse(p.getBoolean("infer_burst", true))
        assertEquals(44100, p.getInt("infer_out_sr", -1))
        // round520 新设置项落盘断言
        assertEquals(0.5f, p.getFloat("infer_rms_mix_rate", -1f), 1e-6f)
        assertEquals(4, p.getInt("infer_cpu_threads", -1))
        assertEquals(12, p.getInt("infer_f0_upkey", -999))
        assertEquals(0.8f, p.getFloat("infer_pad_sec", -1f), 1e-6f)
        assertFalse(p.getBoolean("infer_release_extractor", true))

        // 新实例 = 磁盘回读 (模拟重进设置页)
        val s = InferenceViewModel().uiState.value
        assertEquals(512, s.chunkT)
        assertEquals("cpu", s.backend)
        assertEquals("0", s.fp16)
        assertFalse(s.burst)
        assertEquals(44100, s.outputSampleRate)
        assertEquals(2, s.chunkTIndex)
        assertEquals(0, s.backendIndex) // cpu在首位
        assertEquals(2, s.fp16Index)
        assertEquals(3, s.outputSrIndex)
    }

    @Test
    fun outOfRangeIndexFallsBackToDefaults() {
        val vm = InferenceViewModel()
        vm.setChunkT(99)
        vm.setBackend(99)
        vm.setFp16(99)
        vm.setOutputSampleRate(99)
        val s = vm.uiState.value
        assertEquals(256, s.chunkT)
        assertEquals("cpu", s.backend) // round316: 越界回退到新默认cpu
        assertEquals("", s.fp16)
        assertEquals(0, s.outputSampleRate)
    }

    @Test
    fun unknownStoredValueKeepsValueButUiIndexLandsFirst() {
        prefs().edit { putString("infer_backend", "weird_backend") }
        val s = InferenceViewModel().uiState.value
        assertEquals("存储原值应保留", "weird_backend", s.backend)
        assertEquals("未知值 UI 索引应落第一项", 0, s.backendIndex)
    }
}
