package com.example.kernelsustyleuikit.ui.viewmodel

import androidx.compose.runtime.Immutable
import com.example.kernelsustyleuikit.ui.UiMode
import com.example.kernelsustyleuikit.ui.theme.AppSettings

@Immutable
data class MainActivityUiState(
    val appSettings: AppSettings,
    val pageScale: Float,
    val enableBlur: Boolean,
    val enableFloatingBottomBar: Boolean,
    val enableFloatingBottomBarBlur: Boolean,
    /** round437: 悬浮底栏样式 (0=默认素色胶囊 1=iOS液态玻璃胶囊) */
    val floatingBottomBarStyle: Int = 1,
    val uiMode: UiMode,
)
