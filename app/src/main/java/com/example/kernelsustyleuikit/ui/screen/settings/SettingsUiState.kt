package com.example.kernelsustyleuikit.ui.screen.settings

import androidx.compose.runtime.Immutable
import com.example.kernelsustyleuikit.ui.theme.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import com.example.kernelsustyleuikit.ui.UiMode

@Immutable
data class SettingsUiState(
    val uiMode: String = UiMode.DEFAULT_VALUE,
    val checkUpdate: Boolean = true,
    val themeMode: Int = 0,
    val miuixMonet: Boolean = false,
    val keyColor: Int = 0,
    val colorStyle: String = PaletteStyle.TonalSpot.name,
    val colorSpec: String = ColorSpec.SpecVersion.Default.name,
    val enablePredictiveBack: Boolean = false,
    val enableBlur: Boolean = true,
    /** round437: 默认=我们以前的样式(非悬浮) */
    val enableFloatingBottomBar: Boolean = true,
    val enableFloatingBottomBarBlur: Boolean = true,
    /** round437: 悬浮底栏样式 (0=默认素色胶囊 1=iOS液态玻璃胶囊) */
    val floatingBottomBarStyle: Int = 1,
    val pageScale: Float = 1.0f,
)

@Immutable
data class SettingsScreenActions(
    val onSetCheckUpdate: (Boolean) -> Unit,
    val onOpenTheme: () -> Unit,
    // round304: onOpenModels/onOpenInference 删除 — 模型管理与五旋钮入口已归RVC底栏页
    val onSetUiModeIndex: (Int) -> Unit,
    val onOpenAbout: () -> Unit,
)
