package com.example.kernelsustyleuikit.ui.screen.home

import androidx.compose.runtime.Immutable
import com.example.kernelsustyleuikit.ui.util.LatestVersionInfo

@Immutable
data class HomeUiState(
    val checkUpdateEnabled: Boolean,
    val latestVersionInfo: LatestVersionInfo,
    val currentAppVersionCode: Long,
    val systemInfo: SystemInfo,
)

@Immutable
data class HomeActions(
    val onPermissionsClick: () -> Unit,
    val onOpenUrl: (String) -> Unit,
    // round304: 变声转换入口卡移入RVC底栏页 (用户: 与RVC底栏重合的部分删除) → 主页不再有该action
)
