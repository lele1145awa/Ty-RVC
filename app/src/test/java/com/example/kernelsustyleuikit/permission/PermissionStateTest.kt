package com.example.kernelsustyleuikit.permission

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 权限契约测试 (round172修复的守护): Ty_RVC 的必需权限集 = 空 —
 * 选文件/保存走SAF, 不发通知、不录音、不后台驻留 → requiredGranted 必须恒真,
 * 否则首页权限卡对每个用户永久飘红 (与TXT"零运行时权限可跳过"声明矛盾)。
 * 若未来真加了需要运行时权限的功能, 此测试会失败, 提醒同步改本断言与TXT说明。
 */
class PermissionStateTest {

    @Test
    fun requiredSetIsEmptyForTyRvc() {
        assertTrue(
            "Ty_RVC 空必需权限集: 任何状态下都不应触发首页红卡",
            PermissionState().requiredGranted,
        )
        // 全开也恒真 (性质与值无关, 只表达"没有必需项")
        assertTrue(
            PermissionState(
                storage = true, notification = true,
                microphone = true, batteryWhitelist = true, overlay = true,
            ).requiredGranted,
        )
    }
}
