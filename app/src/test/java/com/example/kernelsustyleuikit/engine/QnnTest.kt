package com.example.kernelsustyleuikit.engine

import ai.onnxruntime.OrtEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Qnn.kt 双函数测试: ①devices() 在 JVM(无QNN插件.so)下必须优雅降级为空列表且可缓存
 * — 这正是"设备缺QNN库时不崩、引擎回退CPU"的保护路径; ②epOptions() 的键构造逻辑
 * (htp才带htp专属键/fp16非空才传/burst开关) — soc_model/htp_arch具体数值由真机探针验。
 */
class QnnTest {

    @Test
    fun devicesGracefulOnJvmAndCached() {
        val env = OrtEnvironment.getEnvironment()
        val d1 = Qnn.devices(env) // 注册失败/无插件 → 不应抛
        val d2 = Qnn.devices(env) // 第二次走缓存
        assertEquals("两次调用应返回同一结果(缓存)", d1, d2)
        println("[QNN] jvm devices=${d1.size}")
        // JVM 无 QNN 插件库 → 必为空; 若断言失败说明环境带了插件, 需复查该测试前提
        assertTrue("JVM下应无QNN设备, 实际=${d1.size}", d1.isEmpty())
    }

    @Test
    fun epOptionsKeyLogic() {
        val htp = Qnn.epOptions("htp", "0", burst = true)
        assertEquals("htp", htp["backend_type"])
        assertTrue("htp必带soc_model", htp.containsKey("soc_model"))
        assertEquals("0", htp["enable_htp_fp16_precision"])
        assertEquals("burst", htp["htp_performance_mode"])

        val cpuBurst = Qnn.epOptions("cpu", "", burst = false)
        assertEquals("cpu", cpuBurst["backend_type"])
        assertFalse("非htp不带fp16键", cpuBurst.containsKey("enable_htp_fp16_precision"))
        assertFalse("非htp不带burst键", cpuBurst.containsKey("htp_performance_mode"))

        val htpAuto = Qnn.epOptions("htp", "", burst = false)
        assertFalse("fp16空串=不传键(引擎默认)", htpAuto.containsKey("enable_htp_fp16_precision"))
    }

    /**
     * round447 探针-产品 EP options 对齐锁: "同 APK 探针 HTP 能跑、产品却回退"的残差排查 —
     * 逐键比对 ProbeActivity.buildEpOpts 已证两者同形 (产品仅多 SM8475 soc 映射修复),
     * 残差只剩会话驻留/内存 (0.0.201/0.0.202 已下药)。本测锁死键集: 多键/少键/改名都红,
     * 防将来两侧漂移后又变成"调用形态"嫌疑。htp_arch 仅已知 SoC 出现 (JVM SOC=null 不触发),
     * 数值映射仍归真机探针验。
     */
    @Test
    fun epOptionsKeySetLockedToProbeParity() {
        val base = setOf("backend_type", "soc_model")
        val full = Qnn.epOptions("htp", "1", burst = true)
        val arch = if (full.containsKey("htp_arch")) setOf("htp_arch") else emptySet()
        assertEquals(
            base + arch + setOf("enable_htp_fp16_precision", "htp_performance_mode"),
            full.keys,
        )
        val fast = Qnn.epOptions("htp", "", burst = true) // 引擎默认档: 不传 fp16 键 (快档)
        assertEquals(base + arch + setOf("htp_performance_mode"), fast.keys)
        val plain = Qnn.epOptions("htp", "", burst = false)
        assertEquals(base + arch, plain.keys)
        val cpu = Qnn.epOptions("cpu", "1", burst = true)
        assertEquals("非 htp 不得带 htp 专属键", base, cpu.keys)
    }

    /**
     * round461: burst-off 会话级闸门 (③内存压力缓解收尾) — 重试成功后后续 HTP 打开
     * 直接 burst-off, 不再每模型白付注定失败的 burst-on 编译。锁: 闸门开关语义 + 还原。
     */
    @Test
    fun burstGateSkipsDoomedBurstAttempts() {
        try {
            Qnn.resetBurstGate()
            assertTrue("闸门未落时 burst 设置照常生效", Qnn.effectiveBurst(true))
            assertFalse("burst=false 恒 false", Qnn.effectiveBurst(false))

            Qnn.burstForcedOff = true // 模拟 burst-off 重试成功 (openOne 落闸)
            assertFalse("闸门落后 burst-on 必被压制 (省掉注定失败的编译尝试)", Qnn.effectiveBurst(true))
            assertFalse(Qnn.effectiveBurst(false))
        } finally {
            Qnn.resetBurstGate()
        }
        assertTrue("resetBurstGate 应还原闸门", Qnn.effectiveBurst(true))
    }
}
