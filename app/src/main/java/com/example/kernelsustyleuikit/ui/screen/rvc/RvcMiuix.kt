package com.example.kernelsustyleuikit.ui.screen.rvc

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.kernelsustyleuikit.R
import com.example.kernelsustyleuikit.ui.component.dialog.rememberConfirmDialog
import com.example.kernelsustyleuikit.ui.component.miuix.GradientBlurTopBar
import com.example.kernelsustyleuikit.ui.component.miuix.PreferenceIcon
import com.example.kernelsustyleuikit.ui.screen.inference.CHUNK_T_OPTIONS
import com.example.kernelsustyleuikit.ui.screen.inference.InferenceUiState
import com.example.kernelsustyleuikit.ui.screen.inference.OUTPUT_SR_OPTIONS
import com.example.kernelsustyleuikit.ui.theme.LocalEnableBlur
import com.example.kernelsustyleuikit.ui.util.LocalPageBackdrop
import com.example.kernelsustyleuikit.ui.util.overScrollTopAppBar
import com.example.kernelsustyleuikit.ui.util.rememberBlurBackdrop
import com.example.kernelsustyleuikit.ui.viewmodel.RvcViewModel.RvcUiState
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SliderDefaults
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * round520 (用户: "把 rvc 设置页重新分类, 分成父子页") — RVC 设置 Miuix 实现:
 * 父页 [RvcSettingsMiuix] = 四分类入口 (模型管理/转换参数/输出/高级选项);
 * 子页 [RvcModelsMiuix]/[RvcParamsMiuix]/[RvcOutputMiuix]/[RvcAdvancedMiuix]
 * 承载各设置项。壳 [RvcSubPageMiuix] 抽公共 (Scaffold+GradientBlurTopBar+返回+
 * capture+可滚内容), 与其它推入式子屏安全区/宽度一致 (round315)。
 * 新设置项 (round520, 滑条/开关): 变调半音/响度跟随/线程数 (转换参数组) +
 * 边缘填充/提取后释放 (高级选项组)。
 */

@Composable
fun RvcSettingsMiuix(
    rvcState: RvcUiState,
    uiState: InferenceUiState,
    actions: RvcScreenActions,
) {
    RvcSubPageMiuix(title = stringResource(R.string.rvc_settings), actions = actions) {
        item {
            Card(modifier = Modifier.padding(top = 6.dp)) {
                ArrowPreference(
                    title = stringResource(R.string.rvc_page_models),
                    summary = if (rvcState.modelReady) "已导入: ${rvcState.modelName}" else "内容模型 / F0 模型 / 变声模型 / 采样噪声",
                    startAction = { PreferenceIcon(Icons.Rounded.Storage) },
                    onClick = actions.onOpenRvcModels,
                )
                ArrowPreference(
                    title = stringResource(R.string.rvc_page_params),
                    summary = "${com.example.kernelsustyleuikit.ui.screen.inference.backendLabel(uiState.backend)} · 分块 ${uiState.chunkT} · 变调 ${if (uiState.f0UpKey > 0) "+${uiState.f0UpKey}" else uiState.f0UpKey} · 响度 ${uiState.rmsMixRate}",
                    startAction = { PreferenceIcon(Icons.Rounded.Speed) },
                    onClick = actions.onOpenRvcParams,
                )
                ArrowPreference(
                    title = stringResource(R.string.rvc_page_output),
                    summary = if (uiState.outputSampleRate == 0) stringResource(R.string.infer_sr_native) else "${uiState.outputSampleRate} Hz",
                    startAction = { PreferenceIcon(Icons.Rounded.GraphicEq) },
                    onClick = actions.onOpenRvcOutput,
                )
                ArrowPreference(
                    title = stringResource(R.string.rvc_page_advanced),
                    summary = "边缘填充 ${uiState.padSec}s · 提取后释放" + if (uiState.releaseExtractor) " 开" else " 关",
                    startAction = { PreferenceIcon(Icons.Rounded.Tune) },
                    onClick = actions.onOpenRvcAdvanced,
                )
            }
        }
    }
}

@Composable
fun RvcModelsMiuix(
    rvcState: RvcUiState,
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

    // F0 模型 (rmvpe.onnx) 槽位: 与内容模型行同款交互 (SAF launcher + 说明弹窗)
    val f0Launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) actions.onImportF0(it)
    }
    val f0InfoTitle = stringResource(R.string.import_f0_info_title)
    val f0InfoMsg = stringResource(R.string.import_f0_info_msg)
    val f0ImportInfoDialog = rememberConfirmDialog(
        onConfirm = { f0Launcher.launch(arrayOf("*/*", "application/octet-stream")) },
    )

    // round433/457: z 采样噪声档 (.pth 导入时烘焙) — 级别清单/标签映射单一来源
    val zNoiseLevels = com.example.kernelsustyleuikit.data.repository.ModelRepository.Z_NOISE_LEVELS
    val zNoiseLabels = mutableListOf<String>()
    for (level in zNoiseLevels) {
        zNoiseLabels.add(stringResource(com.example.kernelsustyleuikit.data.repository.ModelRepository.zNoiseLabelRes(level)))
    }

    RvcSubPageMiuix(title = stringResource(R.string.rvc_page_models), actions = actions) {
        item {
            Card(modifier = Modifier.padding(top = 6.dp, bottom = 24.dp)) {
                ArrowPreference(
                    title = "内容模型",
                    summary = if (rvcState.contentReady) {
                        // round423: 量化内容模型警示 (q8 块阶跃颤音调查结论前置到使用现场)
                        if (rvcState.contentQuantized) {
                            "已导入: ${rvcState.contentName}\n⚠ 量化版 — 已知可能导致块阶跃颤音/纹理失真,建议换成全精度或 fp16 模型"
                        } else {
                            "已导入: ${rvcState.contentName}"
                        }
                    } else {
                        "未导入 — 点击导入.onnx文件"
                    },
                    startAction = { PreferenceIcon(Icons.Rounded.Storage) },
                    onClick = {
                        // round320: 先弹说明弹窗, 确认后才开选择器
                        importInfoDialog.showConfirm(
                            title = importInfoTitle,
                            content = importInfoMsg,
                            confirm = importInfoPick,
                            dismiss = importInfoCancel,
                        )
                    },
                )
                // round526 (用户: "f0 导入卡片做成下拉式选择菜单卡片, 像主题设置页
                // 样式卡片那样, 两个选项, 内置FCPE和自定义, 选自定义下方出现导入卡片") —
                // 下拉两选 + AnimatedVisibility 弹出 (round472 悬浮底栏卡同款模式)
                GlassDropdownPreference(
                    backdrop = LocalPageBackdrop.current,
                    title = stringResource(R.string.f0_source_title),
                    summary = if (rvcState.f0Builtin) {
                        stringResource(R.string.f0_builtin_ready)
                    } else {
                        stringResource(R.string.f0_source_summary)
                    },
                    startAction = { PreferenceIcon(Icons.Rounded.GraphicEq) },
                    items = listOf(
                        stringResource(R.string.f0_source_builtin),
                        stringResource(R.string.f0_source_custom),
                    ),
                    selectedIndex = if (rvcState.f0Builtin) 0 else 1,
                    onSelectedIndexChange = { i -> actions.onSetF0Source(if (i == 0) "builtin" else "custom") },
                )
                androidx.compose.animation.AnimatedVisibility(visible = !rvcState.f0Builtin) {
                    ArrowPreference(
                        title = "F0 模型",
                        summary = if (rvcState.f0Ready) {
                            "已导入: ${rvcState.f0Name}"
                        } else {
                            "未导入 — 点击导入.onnx文件"
                        },
                        startAction = { PreferenceIcon(Icons.Rounded.GraphicEq) },
                        onClick = {
                            f0ImportInfoDialog.showConfirm(
                                title = f0InfoTitle,
                                content = f0InfoMsg,
                                confirm = importInfoPick,
                                dismiss = importInfoCancel,
                            )
                        },
                    )
                }
                ArrowPreference(
                    title = "变声模型",
                    summary = if (rvcState.modelReady) {
                        "已导入: ${rvcState.modelName} · ${rvcState.modelDetail} (点击管理)"
                    } else {
                        "未选中 — 点击进入模型管理导入/选择"
                    },
                    startAction = { PreferenceIcon(Icons.Rounded.MusicNote) },
                    onClick = actions.onOpenModels,
                )
                GlassDropdownPreference(
                    backdrop = LocalPageBackdrop.current,
                    title = stringResource(R.string.rvc_znoise_title),
                    summary = stringResource(R.string.rvc_znoise_summary),
                    startAction = { PreferenceIcon(Icons.Rounded.GraphicEq) },
                    items = zNoiseLabels,
                    selectedIndex = zNoiseLevels.indexOf(rvcState.zNoiseLevel).coerceAtLeast(0),
                    onSelectedIndexChange = { i -> actions.onSetZNoise(zNoiseLevels[i]) },
                )
            }
            rvcState.message?.let { msg ->
                Text(
                    text = msg,
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                    color = if (rvcState.messageIsError) colorScheme.error else colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
fun RvcParamsMiuix(
    @Suppress("UNUSED_PARAMETER") rvcState: RvcUiState,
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

    RvcSubPageMiuix(title = stringResource(R.string.rvc_page_params), actions = actions) {
        item {
            Card(modifier = Modifier.padding(top = 6.dp)) {
                GlassDropdownPreference(
                    backdrop = LocalPageBackdrop.current,
                    title = stringResource(R.string.infer_chunk_t),
                    summary = stringResource(R.string.infer_chunk_t_summary),
                    startAction = { PreferenceIcon(Icons.Rounded.Crop) },
                    items = chunkLabels,
                    selectedIndex = uiState.chunkTIndex,
                    onSelectedIndexChange = actions.onSetChunkT,
                )
                GlassDropdownPreference(
                    backdrop = LocalPageBackdrop.current,
                    title = stringResource(R.string.live_latency_title),
                    summary = stringResource(R.string.live_latency_summary),
                    startAction = { PreferenceIcon(Icons.Rounded.Timer) },
                    items = listOf(stringResource(R.string.live_latency_low), stringResource(R.string.live_latency_stable)),
                    selectedIndex = if (uiState.livePreferStability) 1 else 0,
                    onSelectedIndexChange = actions.onSetLiveLatency,
                )
                GlassDropdownPreference(
                    backdrop = LocalPageBackdrop.current,
                    title = stringResource(R.string.infer_backend),
                    summary = stringResource(R.string.infer_backend_summary),
                    startAction = { PreferenceIcon(Icons.Rounded.Speed) },
                    items = backendLabels,
                    selectedIndex = uiState.backendIndex,
                    onSelectedIndexChange = actions.onSetBackend,
                )
                GlassDropdownPreference(
                    backdrop = LocalPageBackdrop.current,
                    title = stringResource(R.string.infer_fp16),
                    summary = stringResource(R.string.infer_fp16_summary),
                    startAction = { PreferenceIcon(Icons.Rounded.Tune) },
                    items = fp16Labels,
                    selectedIndex = uiState.fp16Index,
                    onSelectedIndexChange = actions.onSetFp16,
                )
                SwitchPreference(
                    title = stringResource(R.string.infer_burst),
                    summary = stringResource(R.string.infer_burst_summary),
                    startAction = { PreferenceIcon(Icons.Rounded.FlashOn) },
                    checked = uiState.burst,
                    onCheckedChange = actions.onSetBurst,
                )
                // round520 (设置项补齐, 用户批令): 变调/响度跟随/线程数 滑条
                RvcSliderRow(
                    title = stringResource(R.string.infer_upkey_title),
                    summary = stringResource(R.string.infer_upkey_summary),
                    // round528 插话: 正数显示 + 号
                    valueText = if (uiState.f0UpKey > 0) "+${uiState.f0UpKey}" else "${uiState.f0UpKey}",
                    value = uiState.f0UpKey.toFloat(),
                    range = -20f..20f, // round524: ±12→±20
                    onValueChange = { actions.onSetF0UpKey(it.toInt()) },
                )
                RvcSliderRow(
                    title = stringResource(R.string.infer_rms_title),
                    summary = stringResource(R.string.infer_rms_summary),
                    valueText = String.format("%.2f", uiState.rmsMixRate),
                    value = uiState.rmsMixRate,
                    range = 0f..1f,
                    // round525 插话: 0.01 取整
                    onValueChange = { actions.onSetRmsMixRate((it * 100).toInt() / 100f) },
                )
                RvcSliderRow(
                    title = stringResource(R.string.infer_threads_title),
                    summary = stringResource(R.string.infer_threads_summary),
                    valueText = if (uiState.cpuThreads == 0) "自动" else "${uiState.cpuThreads}",
                    value = uiState.cpuThreads.toFloat(),
                    range = 0f..8f,
                    onValueChange = { actions.onSetCpuThreads(it.toInt()) },
                )
            }
        }
    }
}

@Composable
fun RvcOutputMiuix(
    @Suppress("UNUSED_PARAMETER") rvcState: RvcUiState,
    uiState: InferenceUiState,
    actions: RvcScreenActions,
) {
    val outSrLabels = listOf(stringResource(R.string.infer_sr_native)) +
        OUTPUT_SR_OPTIONS.drop(1).map { "$it Hz" }
    RvcSubPageMiuix(title = stringResource(R.string.rvc_page_output), actions = actions) {
        item {
            Card(modifier = Modifier.padding(top = 6.dp, bottom = 24.dp)) {
                GlassDropdownPreference(
                    backdrop = LocalPageBackdrop.current,
                    title = stringResource(R.string.infer_out_sr),
                    summary = stringResource(R.string.infer_out_sr_summary),
                    startAction = { PreferenceIcon(Icons.Rounded.GraphicEq) },
                    items = outSrLabels,
                    selectedIndex = uiState.outputSrIndex,
                    onSelectedIndexChange = actions.onSetOutputSampleRate,
                )
            }
        }
    }
}

@Composable
fun RvcAdvancedMiuix(
    @Suppress("UNUSED_PARAMETER") rvcState: RvcUiState,
    uiState: InferenceUiState,
    actions: RvcScreenActions,
) {
    RvcSubPageMiuix(title = stringResource(R.string.rvc_page_advanced), actions = actions) {
        item {
            Card(modifier = Modifier.padding(top = 6.dp, bottom = 24.dp)) {
                RvcSliderRow(
                    title = stringResource(R.string.infer_padsec_title),
                    summary = stringResource(R.string.infer_padsec_summary),
                    valueText = String.format("%.2f s", uiState.padSec),
                    value = uiState.padSec,
                    range = 0f..1f,
                    // round528 插话: 精确到 0.01 (原 0.1)
                    onValueChange = { actions.onSetPadSec((it * 100).toInt() / 100f) },
                )
                SwitchPreference(
                    title = stringResource(R.string.infer_release_title),
                    summary = stringResource(R.string.infer_release_summary),
                    startAction = { PreferenceIcon(Icons.Rounded.Tune) },
                    checked = uiState.releaseExtractor,
                    onCheckedChange = actions.onSetReleaseExtractor,
                )
            }
        }
    }
}

/** round520: 设置项滑条行 (标题+摘要+当前值+miuix Slider) — 转换参数/高级子页共用 */
@Composable
private fun RvcSliderRow(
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
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = colorScheme.onSurface,
            )
            Text(
                text = valueText,
                fontSize = 15.sp,
                color = colorScheme.onSurfaceVariantActions,
            )
        }
        Text(
            text = summary,
            fontSize = 12.sp,
            color = colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            hapticEffect = SliderDefaults.SliderHapticEffect.Step,
        )
    }
}

/**
 * RVC 子页公共壳 (round520): Scaffold+GradientBlurTopBar+返回+capture+可滚内容 —
 * 与原 RvcMiuix 单页壳同构 (安全区/宽度与其它推入式子屏一致, round315)。
 */
@Composable
private fun RvcSubPageMiuix(
    title: String,
    actions: RvcScreenActions,
    content: LazyListScope.() -> Unit,
) {
    val scrollBehavior = MiuixScrollBehavior()
    val enableBlur = LocalEnableBlur.current
    val backdrop = rememberBlurBackdrop(enableBlur)
    val listState = rememberLazyListState()

    Scaffold(
        topBar = {
            GradientBlurTopBar(
                title = title,
                scrollBehavior = scrollBehavior,
                backdrop = backdrop,
                isContentScrolled = listState.canScrollBackward,
                navigationIcon = {
                    GlassIconButton(onClick = actions.onBack) {
                        Icon(
                            imageVector = MiuixIcons.Symbol.ChevronBackward.toImageVector(),
                            contentDescription = null,
                            tint = colorScheme.onBackground,
                        )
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
                contentPadding = innerPadding,
                overscrollEffect = null,
                content = content,
            )
        }
    }
}
