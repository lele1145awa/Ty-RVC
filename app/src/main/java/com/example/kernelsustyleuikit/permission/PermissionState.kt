package com.example.kernelsustyleuikit.permission

data class PermissionState(
    val storage: Boolean = false,
    val notification: Boolean = false,
    val microphone: Boolean = false,
    val batteryWhitelist: Boolean = false,
    val overlay: Boolean = false,
) {
    /**
     * Ty_RVC 的必需权限集 = 空 (选文件/保存走SAF, 不发通知不录音不后台驻留, 见TXT待办2)
     * → 恒真: 首页权限卡不再因模板遗留的 mic/battery 等永远飘红 (round172修复;
     *   权限页仍可点进去看各项状态, 只是"必需"语义按本项目实际需求定义)。
     */
    val requiredGranted: Boolean
        get() = true
}
