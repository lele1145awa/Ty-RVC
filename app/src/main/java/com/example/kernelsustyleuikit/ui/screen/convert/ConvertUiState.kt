package com.example.kernelsustyleuikit.ui.screen.convert

import androidx.compose.runtime.Immutable

@Immutable
data class ConvertUiState(
    val inputName: String? = null,
    val inputInfo: String? = null,          // "文件名 · 12.3 s · 44100 Hz"
    val voiceModelName: String? = null,     // 已选中的变声模型
    val contentReady: Boolean = false,      // 内容模型 (contentvec) 已导入
    val settingsSummary: String = "",       // 推理设置摘要
    val running: Boolean = false,
    val stage: String = "",
    val resultPath: String? = null,         // 转换结果 (cache wav)
    val canPlay: Boolean = false,
    val message: String? = null,
    val messageIsError: Boolean = false,
)

@Immutable
data class ConvertScreenActions(
    val onPickInput: () -> Unit,
    // round319: onImportContent已删 — 内容模型导入归子屏RVC设置 (父页卡片去重)
    val onConvert: () -> Unit,
    val onCancel: () -> Unit,
    val onPlayToggle: () -> Unit,
    val onSave: () -> Unit,
    val onRefresh: () -> Unit,
    val onBack: () -> Unit,
    /** 实时变声开/关 (待办7第④步; 默认空保护既有构造与测试) */
    val onToggleLive: () -> Unit = {},
    /** 导出暂存的实时录音 (round305; 默认空保护既有构造与测试) */
    val onSaveLive: () -> Unit = {},
)
