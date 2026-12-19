package com.example.kernelsustyleuikit.ui.screen.about

import androidx.compose.runtime.Immutable

@Immutable
data class AboutUiState(
    val title: String,
    val appName: String,
    val versionName: String,
)

@Immutable
data class AboutScreenActions(
    val onBack: () -> Unit,
    val onOpenLink: (String) -> Unit,
    /** round433: 开源许可/感谢名单 子页入口 (带默认兼容旧构造) */
    val onOpenLicenses: () -> Unit = {},
    val onOpenThanks: () -> Unit = {},
    /** round518: 用户协议/隐私政策子页入口 (开源许可卡上方两卡) */
    val onOpenTerms: () -> Unit = {},
    val onOpenPrivacy: () -> Unit = {},
)
