package com.example.kernelsustyleuikit.data.repository

import com.example.kernelsustyleuikit.TemplateApplication
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * round457 z 噪声档位契约锁 (用户①沙音杠杆的接口): 档位字符串→系数映射此前无锁,
 * 档位清单/标签还是 RvcMiuix/RvcMaterial 双份位置配对 (注释自认"顺序须一致"=漂移温床)。
 * 本测锁: ①档位顺序=关闭/低/中/高 (UI 下拉位置↔值一一对应) ②四档系数精确值
 * (0/0.33333/0.66666/1.0, 与 ZNoisePatchTest 模板常量同值) ③未知档位回退关断
 * ④四档标签资源互异 (标签可区分)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TemplateApplication::class)
class ZNoiseLevelMappingTest {

    @Test
    fun levelOrderAndCoefficientsLocked() {
        assertEquals(
            "档位顺序=关闭/低/中/高 (UI 下拉位置↔值一一对应)",
            listOf("off", "low", "mid", "high"),
            ModelRepository.Z_NOISE_LEVELS,
        )
        val repo = ModelRepository()
        assertEquals(0f, repo.zNoiseFromLevel("off"), 0f)
        assertEquals(0.66666f, repo.zNoiseFromLevel("low"), 0f)
        assertEquals(1.0f, repo.zNoiseFromLevel("mid"), 0f)
        assertEquals(1.33333f, repo.zNoiseFromLevel("high"), 0f)
        assertEquals("未知档位回退关断", 0f, repo.zNoiseFromLevel("bogus"), 0f)
    }

    @Test
    fun labelResourcesAreDistinctPerLevel() {
        val res = ModelRepository.Z_NOISE_LEVELS.map { ModelRepository.zNoiseLabelRes(it) }
        assertEquals("四档标签资源互异 (标签可区分)", 4, res.toSet().size)
    }
}
