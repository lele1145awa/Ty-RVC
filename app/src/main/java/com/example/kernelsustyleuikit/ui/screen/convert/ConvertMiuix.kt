package com.example.kernelsustyleuikit.ui.screen.convert

import top.yukonga.miuix.kmp.glass.GlassIconButton

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.kernelsustyleuikit.R
import com.example.kernelsustyleuikit.ui.theme.LocalEnableBlur
import com.example.kernelsustyleuikit.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.blur.layerBackdrop
import androidx.compose.foundation.lazy.rememberLazyListState
import com.example.kernelsustyleuikit.ui.component.miuix.GradientBlurTopBar
import com.example.kernelsustyleuikit.ui.component.miuix.PreferenceIcon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import com.example.kernelsustyleuikit.ui.util.overScrollTopAppBar
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/** 变声转换 — Miuix 实现 */
@Composable
fun ConvertMiuix(
    uiState: ConvertUiState,
    actions: ConvertScreenActions,
    playing: Boolean,
    liveState: com.example.kernelsustyleuikit.ui.viewmodel.LiveViewModel.LiveUiState? = null,
    onToggleLive: (() -> Unit)? = null, // 实时开/关 (待办7④; 默认null保护既有测试)
    onSaveLive: (() -> Unit)? = null, // 暂存录音导出 (round305; 默认null保护既有测试)
    showBack: Boolean = true, // round315父子屏: tab落地页隐藏返回 (默认true保护既有测试)
    onOpenSettings: (() -> Unit)? = null, // round315: "RVC设置"子屏入口行 (null=不显示, 保护既有测试)
    bottomInnerPadding: Dp = 0.dp, // round315: tab形态下避开底栏
) {
    val scrollBehavior = MiuixScrollBehavior()
    val enableBlur = LocalEnableBlur.current
    val backdrop = rememberBlurBackdrop(enableBlur)
    val listState = rememberLazyListState()

    val inputEmpty = stringResource(R.string.convert_input_empty)
    val runHint = stringResource(R.string.convert_run_hint)

    Scaffold(
        topBar = {
            GradientBlurTopBar(
                title = stringResource(R.string.convert_title),
                scrollBehavior = scrollBehavior,
                backdrop = backdrop,
                isContentScrolled = listState.canScrollBackward,
                navigationIcon = {
                    if (showBack) { // round315: tab落地页无返回键
                        // round455: GlassIconButton 全面替用 (0.0.195 "所有新特性用上"欠账收口)
                        GlassIconButton(onClick = actions.onBack) {
                            Icon(
                                imageVector = MiuixIcons.Symbol.ChevronBackward.toImageVector(),
                                contentDescription = null,
                                tint = colorScheme.onBackground
                            )
                        }
                    }
                },
            )
        },
        popupHost = { },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxHeight()
                    .scrollEndHaptic()
                    .overScrollTopAppBar(scrollBehavior)
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .padding(horizontal = 12.dp),
                contentPadding = PaddingValues(
                    start = innerPadding.calculateStartPadding(LocalLayoutDirection.current),
                    top = innerPadding.calculateTopPadding(),
                    end = innerPadding.calculateEndPadding(LocalLayoutDirection.current),
                    bottom = innerPadding.calculateBottomPadding() + bottomInnerPadding, // round315: tab避开底栏
                ),
                overscrollEffect = null,
            ) {
                // round315父子屏: "RVC设置"子屏入口 (首项, 父→子)
                onOpenSettings?.let { openSettings ->
                    item {
                        Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
                            ArrowPreference(
                                title = stringResource(R.string.rvc_settings),
                                summary = stringResource(R.string.rvc_settings_summary),
                                startAction = { PreferenceIcon(Icons.Rounded.Settings) },
                                onClick = { openSettings() },
                            )
                        }
                    }
                }
                item {
                    // 输入音频
                    Card(
                        modifier = Modifier.padding(top = 12.dp).fillMaxWidth(),
                    ) {
                        ArrowPreference(
                            title = stringResource(R.string.convert_input),
                            summary = uiState.inputInfo ?: inputEmpty,
                            startAction = { PreferenceIcon(Icons.Rounded.AudioFile) },
                            onClick = actions.onPickInput,
                        )
                    }

                    // round319父子屏去重: 原"内容模型"/"变声模型"两卡与子屏RVC设置重复, 已删 —
                    // 父页只留最上层"RVC设置"入口卡, 模型/内容配置一律进子屏 (用户指示)

                    // 开始转换
                    Card(
                        modifier = Modifier.padding(top = 12.dp).fillMaxWidth(),
                    ) {
                        ArrowPreference(
                            title = stringResource(R.string.convert_run),
                            summary = if (uiState.running) uiState.stage else runHint,
                            startAction = { PreferenceIcon(Icons.Rounded.PlayArrow) },
                            onClick = actions.onConvert,
                        )
                    }

                    if (uiState.running) {
                        Card(
                            modifier = Modifier.padding(top = 12.dp).fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = uiState.stage,
                                    fontSize = 13.sp,
                                    color = colorScheme.onBackground.copy(alpha = 0.7f)
                                )
                            }
                        }
                        Card(
                            modifier = Modifier.padding(top = 12.dp).fillMaxWidth(),
                        ) {
                            ArrowPreference(
                                title = stringResource(R.string.convert_cancel),
                                summary = "",
                                startAction = { PreferenceIcon(Icons.Rounded.Close) },
                                onClick = actions.onCancel,
                            )
                        }
                    }

                    // 结果: 播放 / 保存
                    if (uiState.canPlay) {
                        Card(
                            modifier = Modifier.padding(top = 12.dp).fillMaxWidth(),
                        ) {
                            ArrowPreference(
                                title = stringResource(if (playing) R.string.convert_stop else R.string.convert_play),
                                summary = "",
                                startAction = { PreferenceIcon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow) },
                                onClick = actions.onPlayToggle,
                            )
                            ArrowPreference(
                                title = stringResource(R.string.convert_save),
                                startAction = { PreferenceIcon(Icons.Rounded.Save) },
                                onClick = actions.onSave,
                            )
                        }
                    }

                    // 结果消息
                    uiState.message?.let { msg ->
                        Card(
                            modifier = Modifier.padding(top = 12.dp).fillMaxWidth(),
                        ) {
                            Text(
                                text = msg,
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                fontSize = 13.sp,
                                color = if (uiState.messageIsError) Color(0xFFD32F2F)
                                else colorScheme.onBackground
                            )
                        }
                    }
                    // 实时变声 (待办7第④步)
                    Card(
                        modifier = Modifier.padding(top = 12.dp).fillMaxWidth(),
                    ) {
                        ArrowPreference(
                            title = stringResource(R.string.live_title),
                            summary = if (liveState?.running == true) {
                                "转换中… ${liveState.lastConvertMs} ms/跳 · 均${liveState.avgConvertMs}/峰${liveState.maxConvertMs} (点击停止)"
                            } else {
                                "点击开始"
                            },
                            startAction = { PreferenceIcon(if (liveState?.running == true) Icons.Rounded.Pause else Icons.Rounded.PlayArrow) },
                            onClick = { onToggleLive?.invoke() },
                        )
                        // round305: 停止后暂存录音的导出入口 (有暂存才露出)
                        if (liveState?.recordedPath != null) {
                            ArrowPreference(
                                title = "保存录音",
                                summary = "导出暂存的输出录音 (WAV)",
                                startAction = { PreferenceIcon(Icons.Rounded.Save) },
                                onClick = { onSaveLive?.invoke() },
                            )
                        }
                    }
                    liveState?.message?.let { msg ->
                        // round492 (goal: 间距节奏一致性) — 页内卡间距统一 12dp (原 8/12 两值自相不一)
                    Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
                            Text(
                                text = msg,
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                fontSize = 13.sp,
                                color = if (liveState.messageIsError) Color(0xFFD32F2F) else colorScheme.onBackground
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}
