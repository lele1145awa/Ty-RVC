package com.example.kernelsustyleuikit.ui.screen.convert

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import com.example.kernelsustyleuikit.ui.component.material.IndeterminateWavyProgress
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.kernelsustyleuikit.R
import com.example.kernelsustyleuikit.ui.component.material.SegmentedColumn
import com.example.kernelsustyleuikit.ui.component.material.SegmentedListItem

/** 变声转换 — Material 实现 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ConvertMaterial(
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
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())

    val inputEmpty = stringResource(R.string.convert_input_empty)
    val playText = stringResource(R.string.convert_play)
    val stopText = stringResource(R.string.convert_stop)

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                navigationIcon = {
                    if (showBack) { // round315: tab落地页无返回键
                        IconButton(onClick = actions.onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                        }
                    }
                },
                title = { Text(stringResource(R.string.convert_title)) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surface
                ),
                windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                scrollBehavior = scrollBehavior
            )
        },
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .padding(paddingValues)
                .padding(bottom = bottomInnerPadding) // round315: tab形态避开底栏
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .verticalScroll(rememberScrollState())
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            // round315父子屏: "RVC设置"子屏入口 (首行, 父→子)
            onOpenSettings?.let { openSettings ->
                SegmentedColumn(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    content = listOf {
                        SegmentedListItem(
                            onClick = { openSettings() },
                            headlineContent = { Text(stringResource(R.string.rvc_settings)) },
                            supportingContent = { Text(stringResource(R.string.rvc_settings_summary)) },
                            leadingContent = { Icon(Icons.Filled.Settings, contentDescription = null) },
                        )
                    },
                )
            }

            // 输入音频
            SegmentedColumn(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                content = listOf {
                    SegmentedListItem(
                        onClick = actions.onPickInput,
                        headlineContent = { Text(stringResource(R.string.convert_input)) },
                        supportingContent = { Text(uiState.inputInfo ?: inputEmpty) },
                        leadingContent = { Icon(Icons.Filled.AudioFile, contentDescription = null) },
                    )
                }
            )

            // round319父子屏去重: 原"内容模型"/"变声模型"两行与子屏RVC设置重复, 已删 —
            // 父页只留最上层"RVC设置"入口卡, 模型/内容配置一律进子屏 (用户指示)

            // 开始转换
            SegmentedColumn(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                content = listOf {
                    SegmentedListItem(
                        onClick = actions.onConvert,
                        headlineContent = { Text(stringResource(R.string.convert_run)) },
                        supportingContent = {
                            Text(if (uiState.running) uiState.stage else stringResource(R.string.convert_run_hint))
                        },
                        leadingContent = { Icon(Icons.Filled.PlayArrow, contentDescription = null) },
                    )
                }
            )

            if (uiState.running) {
                // round428: 无限循环波浪线进度条 (material3 1.5.0 LinearWavyProgressIndicator 的
                // 无 progress 参数 indeterminate 重载, 见 IndeterminateWavyProgress KDoc)
                IndeterminateWavyProgress(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                )
                Text(
                    text = uiState.stage,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
                SegmentedColumn(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    content = listOf {
                        SegmentedListItem(
                            onClick = actions.onCancel,
                            headlineContent = { Text(stringResource(R.string.convert_cancel)) },
                            leadingContent = { Icon(Icons.Filled.Close, contentDescription = null) },
                        )
                    }
                )
            }

            // 结果: 播放 / 保存
            if (uiState.canPlay) {
                SegmentedColumn(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    content = listOf(
                        {
                            SegmentedListItem(
                                onClick = actions.onPlayToggle,
                                headlineContent = { Text(if (playing) stopText else playText) },
                                leadingContent = {
                                    Icon(
                                        if (playing) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                                        contentDescription = null
                                    )
                                },
                            )
                        },
                        {
                            SegmentedListItem(
                                onClick = actions.onSave,
                                headlineContent = { Text(stringResource(R.string.convert_save)) },
                                leadingContent = { Icon(Icons.Filled.Save, contentDescription = null) },
                            )
                        },
                    )
                )
            }

            // 结果消息
            uiState.message?.let { msg ->
                Text(
                    text = msg,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (uiState.messageIsError) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.primary
                )
            }
            // 实时变声 (待办7第④步): 开/关 + 每跳耗时 (权限由ConvertScreen启动器把关)
            SegmentedColumn(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                content = buildList {
                    add {
                        SegmentedListItem(
                            onClick = { onToggleLive?.invoke() },
                            headlineContent = {
                                Text(
                                    when {
                                        liveState == null -> stringResource(R.string.live_title) + " · 点击开始"
                                        liveState.running -> "实时转换中… ${liveState.lastConvertMs} ms/跳 · 均${liveState.avgConvertMs} 峰${liveState.maxConvertMs} · 点击停止"
                                        else -> stringResource(R.string.live_title) + " · 点击开始"
                                    },
                                )
                            },
                            leadingContent = {
                                Icon(
                                    if (liveState?.running == true) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                                    contentDescription = null,
                                )
                            },
                        )
                    }
                    // round305: 停止后暂存录音的导出入口 (有暂存才露出)
                    if (liveState?.recordedPath != null) {
                        add {
                            SegmentedListItem(
                                onClick = { onSaveLive?.invoke() },
                                headlineContent = { Text("保存录音") },
                                leadingContent = { Icon(Icons.Filled.Save, contentDescription = null) },
                            )
                        }
                    }
                },
            )
            liveState?.message?.let { msg ->
                Text(
                    text = msg,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (liveState.messageIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}
