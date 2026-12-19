package com.example.kernelsustyleuikit.ui.screen.rvc

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.kernelsustyleuikit.R
import com.example.kernelsustyleuikit.ui.component.dialog.rememberConfirmDialog
import com.example.kernelsustyleuikit.ui.component.material.SegmentedColumn
import com.example.kernelsustyleuikit.ui.component.material.SegmentedDropdownItem
import com.example.kernelsustyleuikit.ui.component.material.SegmentedListItem
import com.example.kernelsustyleuikit.ui.component.material.SegmentedSwitchItem
import com.example.kernelsustyleuikit.ui.screen.inference.CHUNK_T_OPTIONS
import com.example.kernelsustyleuikit.ui.screen.inference.OUTPUT_SR_OPTIONS
import com.example.kernelsustyleuikit.ui.screen.inference.InferenceUiState

/**
 * round520 (用户: "把 rvc 设置页重新分类, 分成父子页") — RVC 设置 Material 实现:
 * 父页 [RvcSettingsMaterial] = 四分类入口; 子页承载各设置项。
 * 壳 [RvcSubPageMaterial] 抽公共 (Scaffold+LargeFlexibleTopAppBar+返回+safeDrawing,
 * round315 安全区统一)。新设置项: 变调/响度跟随/线程数滑条 + 边缘填充滑条/提取后释放开关。
 */

@Composable
fun RvcSettingsMaterial(
    rvcState: com.example.kernelsustyleuikit.ui.viewmodel.RvcViewModel.RvcUiState,
    uiState: InferenceUiState,
    actions: RvcScreenActions,
) {
    RvcSubPageMaterial(title = stringResource(R.string.rvc_settings), actions = actions) {
        SegmentedColumn(
            title = stringResource(R.string.rvc_settings),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            content = listOf(
                {
                    SegmentedListItem(
                        onClick = actions.onOpenRvcModels,
                        headlineContent = { Text(stringResource(R.string.rvc_page_models)) },
                        supportingContent = {
                            Text(if (rvcState.modelReady) "已导入: ${rvcState.modelName}" else "内容模型 / F0 模型 / 变声模型 / 采样噪声")
                        },
                    )
                },
                {
                    SegmentedListItem(
                        onClick = actions.onOpenRvcParams,
                        headlineContent = { Text(stringResource(R.string.rvc_page_params)) },
                        supportingContent = {
                            Text("${com.example.kernelsustyleuikit.ui.screen.inference.backendLabel(uiState.backend)} · 分块 ${uiState.chunkT} · 变调 ${if (uiState.f0UpKey > 0) "+${uiState.f0UpKey}" else uiState.f0UpKey} · 响度 ${uiState.rmsMixRate}")
                        },
                    )
                },
                {
                    SegmentedListItem(
                        onClick = actions.onOpenRvcOutput,
                        headlineContent = { Text(stringResource(R.string.rvc_page_output)) },
                        supportingContent = {
                            Text(if (uiState.outputSampleRate == 0) stringResource(R.string.infer_sr_native) else "${uiState.outputSampleRate} Hz")
                        },
                    )
                },
                {
                    SegmentedListItem(
                        onClick = actions.onOpenRvcAdvanced,
                        headlineContent = { Text(stringResource(R.string.rvc_page_advanced)) },
                        supportingContent = {
                            Text("边缘填充 ${uiState.padSec}s · 提取后释放" + if (uiState.releaseExtractor) " 开" else " 关")
                        },
                    )
                },
            ),
        )
        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
fun RvcModelsMaterial(
    rvcState: com.example.kernelsustyleuikit.ui.viewmodel.RvcViewModel.RvcUiState,
    @Suppress("UNUSED_PARAMETER") uiState: InferenceUiState,
    actions: RvcScreenActions,
) {
    val contentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) actions.onImportContent(it)
    }
    // round320导入说明弹窗: 先讲清"这里该导什么格式/后缀", 再进SAF选择器 (用户指示)
    val importInfoTitle = stringResource(R.string.import_content_info_title)
    val importInfoMsg = stringResource(R.string.import_content_info_msg)
    val importInfoPick = stringResource(R.string.import_info_pick)
    val importInfoCancel = stringResource(R.string.models_cancel)
    val importInfoDialog = rememberConfirmDialog(
        onConfirm = { contentLauncher.launch(arrayOf("*/*", "application/octet-stream")) },
    )

    val f0Launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) actions.onImportF0(it)
    }
    val f0InfoTitle = stringResource(R.string.import_f0_info_title)
    val f0InfoMsg = stringResource(R.string.import_f0_info_msg)
    val f0ImportInfoDialog = rememberConfirmDialog(
        onConfirm = { f0Launcher.launch(arrayOf("*/*", "application/octet-stream")) },
    )

    val zNoiseLevels = com.example.kernelsustyleuikit.data.repository.ModelRepository.Z_NOISE_LEVELS
    val zNoiseLabels = mutableListOf<String>()
    for (level in zNoiseLevels) {
        zNoiseLabels.add(stringResource(com.example.kernelsustyleuikit.data.repository.ModelRepository.zNoiseLabelRes(level)))
    }

    RvcSubPageMaterial(title = stringResource(R.string.rvc_page_models), actions = actions) {
        SegmentedColumn(
            title = stringResource(R.string.rvc_page_models),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            content = listOf(
                {
                    SegmentedListItem(
                        onClick = {
                            importInfoDialog.showConfirm(
                                title = importInfoTitle,
                                content = importInfoMsg,
                                confirm = importInfoPick,
                                dismiss = importInfoCancel,
                            )
                        },
                        headlineContent = { Text("内容模型") },
                        supportingContent = {
                            Text(
                                if (rvcState.contentReady) {
                                    // round423: 量化内容模型警示 (q8 块阶跃颤音调查结论前置到使用现场)
                                    if (rvcState.contentQuantized) {
                                        "已导入: ${rvcState.contentName}\n⚠ 量化版 — 已知可能导致块阶跃颤音/纹理失真,建议换成全精度或 fp16 模型"
                                    } else {
                                        "已导入: ${rvcState.contentName}"
                                    }
                                } else {
                                    "未导入 — 点击导入.onnx文件"
                                },
                            )
                        },
                    )
                },
                {
                    // round526: F0 来源下拉 (内置 FCPE / 自定义) — 选自定义弹出导入卡
                    SegmentedDropdownItem(
                        icon = Icons.Filled.GraphicEq,
                        title = stringResource(R.string.f0_source_title),
                        summary = if (rvcState.f0Builtin) {
                            stringResource(R.string.f0_builtin_ready)
                        } else {
                            stringResource(R.string.f0_source_summary)
                        },
                        items = listOf(
                            stringResource(R.string.f0_source_builtin),
                            stringResource(R.string.f0_source_custom),
                        ),
                        selectedIndex = if (rvcState.f0Builtin) 0 else 1,
                        onItemSelected = { i -> actions.onSetF0Source(if (i == 0) "builtin" else "custom") },
                    )
                },
                {
                    androidx.compose.animation.AnimatedVisibility(visible = !rvcState.f0Builtin) {
                        SegmentedListItem(
                            onClick = {
                                f0ImportInfoDialog.showConfirm(
                                    title = f0InfoTitle,
                                    content = f0InfoMsg,
                                    confirm = importInfoPick,
                                    dismiss = importInfoCancel,
                                )
                            },
                            headlineContent = { Text("F0 模型") },
                            supportingContent = {
                                Text(
                                    if (rvcState.f0Ready) {
                                        "已导入: ${rvcState.f0Name}"
                                    } else {
                                        "未导入 — 点击导入.onnx文件"
                                    },
                                )
                            },
                        )
                    }
                },
                {
                    SegmentedListItem(
                        onClick = {
                            actions.onOpenModels()
                            actions.onRefresh() // 返回时 LifecycleResume 也会刷, 双保险
                        },
                        headlineContent = { Text("变声模型") },
                        supportingContent = {
                            Text(
                                if (rvcState.modelReady) {
                                    "已导入: ${rvcState.modelName} · ${rvcState.modelDetail} (点击管理)"
                                } else {
                                    "未选中 — 点击进入模型管理导入/选择"
                                },
                            )
                        },
                    )
                },
                {
                    SegmentedDropdownItem(
                        icon = Icons.Filled.GraphicEq,
                        title = stringResource(R.string.rvc_znoise_title),
                        summary = stringResource(R.string.rvc_znoise_summary),
                        items = zNoiseLabels,
                        selectedIndex = zNoiseLevels.indexOf(rvcState.zNoiseLevel).coerceAtLeast(0),
                        onItemSelected = { i -> actions.onSetZNoise(zNoiseLevels[i]) },
                    )
                },
            ),
        )
        rvcState.message?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.bodySmall,
                color = if (rvcState.messageIsError) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                },
                modifier = Modifier.padding(horizontal = 20.dp),
            )
        }
        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
fun RvcParamsMaterial(
    @Suppress("UNUSED_PARAMETER") rvcState: com.example.kernelsustyleuikit.ui.viewmodel.RvcViewModel.RvcUiState,
    uiState: InferenceUiState,
    actions: RvcScreenActions,
) {
    val chunkLabels = CHUNK_T_OPTIONS.map { "$it" }
    val backendLabels = com.example.kernelsustyleuikit.ui.screen.inference.BACKEND_OPTIONS.map {
        com.example.kernelsustyleuikit.ui.screen.inference.backendLabel(it)
    }
    val fp16Labels = mutableListOf<String>()
    for (v in com.example.kernelsustyleuikit.ui.screen.inference.FP16_OPTIONS) {
        fp16Labels.add(stringResource(com.example.kernelsustyleuikit.ui.screen.inference.fp16LabelRes(v)))
    }

    RvcSubPageMaterial(title = stringResource(R.string.rvc_page_params), actions = actions) {
        SegmentedColumn(
            title = stringResource(R.string.rvc_page_params),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            content = listOf(
                {
                    SegmentedDropdownItem(
                        icon = Icons.Filled.Crop,
                        title = stringResource(R.string.infer_chunk_t),
                        summary = stringResource(R.string.infer_chunk_t_summary),
                        items = chunkLabels,
                        selectedIndex = uiState.chunkTIndex,
                        onItemSelected = actions.onSetChunkT,
                    )
                },
                {
                    SegmentedDropdownItem(
                        icon = Icons.Filled.Timer,
                        title = stringResource(R.string.live_latency_title),
                        summary = stringResource(R.string.live_latency_summary),
                        items = listOf(stringResource(R.string.live_latency_low), stringResource(R.string.live_latency_stable)),
                        selectedIndex = if (uiState.livePreferStability) 1 else 0,
                        onItemSelected = actions.onSetLiveLatency,
                    )
                },
                {
                    SegmentedDropdownItem(
                        icon = Icons.Filled.Speed,
                        title = stringResource(R.string.infer_backend),
                        summary = stringResource(R.string.infer_backend_summary),
                        items = backendLabels,
                        selectedIndex = uiState.backendIndex,
                        onItemSelected = actions.onSetBackend,
                    )
                },
                {
                    SegmentedDropdownItem(
                        icon = Icons.Filled.Tune,
                        title = stringResource(R.string.infer_fp16),
                        summary = stringResource(R.string.infer_fp16_summary),
                        items = fp16Labels,
                        selectedIndex = uiState.fp16Index,
                        onItemSelected = actions.onSetFp16,
                    )
                },
                {
                    SegmentedSwitchItem(
                        icon = Icons.Filled.FlashOn,
                        title = stringResource(R.string.infer_burst),
                        summary = stringResource(R.string.infer_burst_summary),
                        checked = uiState.burst,
                        onCheckedChange = actions.onSetBurst,
                    )
                },
                // round520 (设置项补齐): 变调/响度跟随/线程数 滑条
                {
                    RvcSliderRowMaterial(
                        title = stringResource(R.string.infer_upkey_title),
                        summary = stringResource(R.string.infer_upkey_summary),
                        // round528 插话: 正数显示 + 号
                        valueText = if (uiState.f0UpKey > 0) "+${uiState.f0UpKey}" else "${uiState.f0UpKey}",
                        value = uiState.f0UpKey.toFloat(),
                        range = -20f..20f, // round524: ±12→±20
                        onValueChange = { actions.onSetF0UpKey(it.toInt()) },
                    )
                },
                {
                    RvcSliderRowMaterial(
                        title = stringResource(R.string.infer_rms_title),
                        summary = stringResource(R.string.infer_rms_summary),
                        valueText = String.format("%.2f", uiState.rmsMixRate),
                        value = uiState.rmsMixRate,
                        range = 0f..1f,
                        // round525 插话: 0.01 取整
                        onValueChange = { actions.onSetRmsMixRate((it * 100).toInt() / 100f) },
                    )
                },
                {
                    RvcSliderRowMaterial(
                        title = stringResource(R.string.infer_threads_title),
                        summary = stringResource(R.string.infer_threads_summary),
                        valueText = if (uiState.cpuThreads == 0) "自动" else "${uiState.cpuThreads}",
                        value = uiState.cpuThreads.toFloat(),
                        range = 0f..8f,
                        onValueChange = { actions.onSetCpuThreads(it.toInt()) },
                    )
                },
            ),
        )
        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
fun RvcOutputMaterial(
    @Suppress("UNUSED_PARAMETER") rvcState: com.example.kernelsustyleuikit.ui.viewmodel.RvcViewModel.RvcUiState,
    uiState: InferenceUiState,
    actions: RvcScreenActions,
) {
    val outSrLabels = listOf(stringResource(R.string.infer_sr_native)) +
        OUTPUT_SR_OPTIONS.drop(1).map { "$it Hz" }
    RvcSubPageMaterial(title = stringResource(R.string.rvc_page_output), actions = actions) {
        SegmentedColumn(
            title = stringResource(R.string.rvc_page_output),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            content = listOf {
                SegmentedDropdownItem(
                    icon = Icons.Filled.GraphicEq,
                    title = stringResource(R.string.infer_out_sr),
                    summary = stringResource(R.string.infer_out_sr_summary),
                    items = outSrLabels,
                    selectedIndex = uiState.outputSrIndex,
                    onItemSelected = actions.onSetOutputSampleRate,
                )
            },
        )
        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
fun RvcAdvancedMaterial(
    @Suppress("UNUSED_PARAMETER") rvcState: com.example.kernelsustyleuikit.ui.viewmodel.RvcViewModel.RvcUiState,
    uiState: InferenceUiState,
    actions: RvcScreenActions,
) {
    RvcSubPageMaterial(title = stringResource(R.string.rvc_page_advanced), actions = actions) {
        SegmentedColumn(
            title = stringResource(R.string.rvc_page_advanced),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            content = listOf(
                {
                    RvcSliderRowMaterial(
                        title = stringResource(R.string.infer_padsec_title),
                        summary = stringResource(R.string.infer_padsec_summary),
                        valueText = String.format("%.2f s", uiState.padSec),
                        value = uiState.padSec,
                        range = 0f..1f,
                        // round528 插话: 精确到 0.01 (原 0.1)
                        onValueChange = { actions.onSetPadSec((it * 100).toInt() / 100f) },
                    )
                },
                {
                    SegmentedSwitchItem(
                        icon = Icons.Filled.Tune,
                        title = stringResource(R.string.infer_release_title),
                        summary = stringResource(R.string.infer_release_summary),
                        checked = uiState.releaseExtractor,
                        onCheckedChange = actions.onSetReleaseExtractor,
                    )
                },
            ),
        )
        Spacer(modifier = Modifier.height(24.dp))
    }
}

/** round520: 设置项滑条行 (标题+摘要+当前值+m3 Slider) — 转换参数/高级子页共用 */
@Composable
private fun RvcSliderRowMaterial(
    title: String,
    summary: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = summary,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
        )
    }
}

/**
 * RVC 子页公共壳 (round520): Scaffold+LargeFlexibleTopAppBar+返回+safeDrawing —
 * 与原 RvcMaterial 单页壳同构 (round315 安全区统一)。
 */
@Composable
private fun RvcSubPageMaterial(
    title: String,
    actions: RvcScreenActions,
    content: @Composable () -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                navigationIcon = {
                    IconButton(onClick = actions.onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    }
                },
                title = { Text(title) },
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
                .fillMaxSize()
                .padding(paddingValues)
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .verticalScroll(rememberScrollState()),
        ) {
            content()
        }
    }
}

// round478 (goal: 外观统一) — 自绘 SectionTitle 删除, 分组标题并入 SegmentedColumn(title=)
// (KSU M3 形态同款)
