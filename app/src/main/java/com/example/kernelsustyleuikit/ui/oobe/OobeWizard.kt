package com.example.kernelsustyleuikit.ui.oobe

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode as ComposeBlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.kernelsustyleuikit.BuildConfig
import com.example.kernelsustyleuikit.R
import com.example.kernelsustyleuikit.ui.UiMode
import com.example.kernelsustyleuikit.ui.component.dialog.rememberConfirmDialog
import com.example.kernelsustyleuikit.ui.component.miuix.pressFeedbackClick
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.RadioButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurBlendMode
import top.yukonga.miuix.kmp.blur.BlurColors
import top.yukonga.miuix.kmp.blur.textureBlur
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.icon.symbol.Mic
import top.yukonga.miuix.kmp.icon.symbol.Notifications
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.SinkFeedback

/**
 * OOBE 向导 — 系统 provision 形态的开机向导 (大标题+卡片列表+胶囊按钮+圆钮)。
 * 布局规格/字号为界面实测尺寸 (设计事实), 实现全部为自有 miuix 组件代码 (round339 自有化)。
 *  · 欢迎页 = 纯黑圆钮 + 白色箭头 (round337 "箭头纯黑"=整个按钮纯黑), 「Ty RVC + 箭头」
 *    尽可能靠近屏幕中心 (上下等权布局, 权重块夹住名字+按钮组);
 *  · 全部页面上下安全区加大 +20dp (以屏幕中心对称);
 *  · 欢迎页删去功能描述文案 (只留 标题/名字/版本);
 *  · 权限页 = 权限名+（可选）, 说明只写权限作用, 无联网行;
 *  · 欢迎→免责 = 箭头按钮放大成白(浅色)/黑(深色)屏 (圆心锚点经 LocalOobeArrowAnchor 上报,
 *    转场几何在 OobeScreen 的自绘放大层 — 顺序: ①放大成屏 ②内容淡入);
 *  · 免责 = 条款 13.8sp + 同意勾选门控; 各页动作栏返回; miuix 0.9.5 Sink 按压反馈。
 */
@Composable
fun OobeWizard(state: OobeUiState, actions: OobeActions) {
    when (state.step) {
        0 -> WelcomePage(actions)
        1 -> TermsPage(state, actions)
        2 -> PrivacyPage(state, actions)
        3 -> PermissionPage(state, actions)
        4 -> ModelImportPage(state, actions)
        5 -> AppearancePage(state, actions)
        else -> CongratulationPage(actions)
    }
}

/**
 * 隐私政策页 (round518 用户: "oobe 用户协议页的后面再加一页, 和用户协议一样要
 * 滑动到底部+勾选") — 与 TermsPage 同款门槛: 滑到底 → 5s 倒计时 → 勾选 → 同意。
 */
@Composable
private fun PrivacyPage(state: OobeUiState, actions: OobeActions) {
    var agreed by remember { mutableStateOf(false) }
    val dark = com.example.kernelsustyleuikit.ui.theme.isInDarkTheme()
    val scrollState = rememberScrollState()
    val reachedBottom by remember {
        derivedStateOf { scrollState.maxValue > 0 && !scrollState.canScrollForward }
    }
    LaunchedEffect(reachedBottom) {
        if (reachedBottom) actions.onPrivacyBottomReached()
    }
    Box(Modifier.fillMaxSize()) {
        // round522 (用户插话: "隐私政策页的背景不要用辉光, 和用户协议页一样") —
        // 白(浅色)/黑(深色)整版底 (TermsPage 同款, 盖住 OOBE 辉光背景)
        Box(
            Modifier
                .fillMaxSize()
                .background(if (dark) Color.Black else Color.White),
        )
        OobePageShell(
        title = stringResource(R.string.privacy_title),
        onBack = actions.onBack,
        scrollState = scrollState,
        bottomBar = {
            Spacer(Modifier.weight(1f))
            Button(
                // round521: 滑到底仍是可点门槛 (倒计时已改进页即走)
                onClick = { if (state.lockRemaining <= 0 && agreed && reachedBottom) actions.onAgreePrivacy() },
                enabled = state.lockRemaining <= 0 && agreed && reachedBottom,
                indication = SinkFeedback(),
                colors = ButtonDefaults.buttonColors(
                    color = Color(0xFF3482FF),
                    disabledColor = Color(0xFF3482FF).copy(alpha = 0.35f),
                    contentColor = Color.White,
                    disabledContentColor = Color.White.copy(alpha = 0.55f),
                ),
            ) {
                Text(
                    text = when {
                        !reachedBottom -> stringResource(R.string.oobe_terms_scroll_hint)
                        state.lockRemaining > 0 -> {
                            stringResource(R.string.disclaimer_agree_countdown, state.lockRemaining)
                        }
                        else -> stringResource(R.string.disclaimer_agree)
                    },
                    fontSize = 16.sp,
                )
            }
        },
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.defaultColors(
                MiuixTheme.colorScheme.surfaceContainer,
                MiuixTheme.colorScheme.onSurface,
            ),
        ) {
            Text(
                text = stringResource(R.string.privacy_content),
                fontSize = 13.8.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(12.dp),
            )
        }
        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = agreed,
                    role = Role.Checkbox,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = SinkFeedback(),
                    onValueChange = { agreed = it },
                )
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                state = if (agreed) ToggleableState.On else ToggleableState.Off,
                onClick = { agreed = !agreed },
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.oobe_privacy_check),
                fontSize = 13.8.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        Spacer(Modifier.height(8.dp))
        }
    }
}

/**
 * 模型导入页 (round341 用户新增): 两个导入槽 (SAF) + F0 可选槽 (round427), 右下角蓝色「下一步」= 两模型都导入才可按,
 * 其左侧「›跳过」随时可跳 (稍后可在模型页导入)。
 */
@Composable
private fun ModelImportPage(state: OobeUiState, actions: OobeActions) {
    OobePageShell(
        title = stringResource(R.string.oobe_models_title),
        onBack = actions.onBack,
        subtitle = stringResource(R.string.oobe_models_desc),
        bottomBar = {
            // 「›跳过」在左 (用户: 下一步右下角, 跳过在其左边) — 可点行 + 0.9.5 Sink 反馈
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .pressFeedbackClick(onClick = actions.onSkipModels)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
            ) {
                Icon(
                    imageVector = MiuixIcons.Symbol.ChevronForward.toImageVector(),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.oobe_skip),
                    fontSize = 16.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Spacer(Modifier.weight(1f))
            // 蓝色「下一步」— 两个模型都导入才可按 (用户: 没导入就不能按)
            Button(
                onClick = actions.onContinueModels,
                enabled = state.modelOne != null && state.modelTwo != null,
                indication = SinkFeedback(), // round343 按压反馈
                colors = ButtonDefaults.buttonColors(
                    color = Color(0xFF3482FF),
                    disabledColor = Color(0xFF3482FF).copy(alpha = 0.35f),
                    contentColor = Color.White,
                    disabledContentColor = Color.White.copy(alpha = 0.55f),
                ),
            ) {
                Text(text = stringResource(R.string.oobe_next_step), fontSize = 16.sp)
            }
        },
    ) {
        // round378 导入说明弹窗 (用户: "和 RVC 标签页的模型导入一样, 导入之前显示弹窗"):
        // 先讲清"这里该导什么/什么格式/不支持什么", 确认后才进 SAF 选择器
        // (与 RvcMiuix/ModelsScreen 的 round320 弹窗同文案同链路)
        val infoTitle0 = stringResource(R.string.import_content_info_title)
        val infoMsg0 = stringResource(R.string.import_content_info_msg)
        val infoTitle1 = stringResource(R.string.import_voice_info_title)
        val infoMsg1 = stringResource(R.string.import_voice_info_msg)
        val infoTitle2 = stringResource(R.string.import_f0_info_title)
        val infoMsg2 = stringResource(R.string.import_f0_info_msg)
        val infoPick = stringResource(R.string.import_info_pick)
        val infoCancel = stringResource(R.string.models_cancel)
        val contentInfoDialog = rememberConfirmDialog(onConfirm = { actions.onImportModel(0) })
        val voiceInfoDialog = rememberConfirmDialog(onConfirm = { actions.onImportModel(1) })
        val f0InfoDialog = rememberConfirmDialog(onConfirm = { actions.onImportModel(2) })
        ModelSlotRow(
            title = stringResource(R.string.oobe_model_one),
            importedName = state.modelOne,
            hint = stringResource(R.string.oobe_models_hint_content), // 内容模型只吃 ONNX (round385)
            onImport = {
                contentInfoDialog.showConfirm(
                    title = infoTitle0,
                    content = infoMsg0,
                    confirm = infoPick,
                    dismiss = infoCancel,
                )
            },
        )
        ModelSlotRow(
            title = stringResource(R.string.oobe_model_two),
            importedName = state.modelTwo,
            hint = stringResource(R.string.oobe_models_hint),
            onImport = {
                voiceInfoDialog.showConfirm(
                    title = infoTitle1,
                    content = infoMsg1,
                    confirm = infoPick,
                    dismiss = infoCancel,
                )
            },
        )
        // F0 来源 (round526 用户: "下拉式选择菜单卡片, 两个选项, 内置FCPE和自定义,
        // 选自定义下方出现 F0 模型导入卡片"; round527 小字: 速度/精度取向, 默认内置) —
        // 下拉两选 + AnimatedVisibility 弹出 (样式选择卡片同款模式)
        // F0 来源 (round529 用户: 弹层在 OOBE 不可靠 → 内联展开式; "选择内置FCPE
        // 时下方的F0模型卡片应该不显示"; 卡名"F0模型") — 点行展开两选项, 选中收起;
        // 选自定义才弹出下方 F0 模型导入卡 (样式选择卡片同款 AnimatedVisibility)
        F0SourceInlineSelector(
            builtinSelected = state.f0SourceBuiltin,
            onSelect = { actions.onSetF0Source(it) },
        )
        AnimatedVisibility(
            visible = !state.f0SourceBuiltin,
            enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
            exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
        ) {
            ModelSlotRow(
                title = stringResource(R.string.oobe_model_f0),
                importedName = state.modelF0,
                hint = stringResource(R.string.oobe_model_f0_hint),
                onImport = {
                    f0InfoDialog.showConfirm(
                        title = infoTitle2,
                        content = infoMsg2,
                        confirm = infoPick,
                        dismiss = infoCancel,
                    )
                },
            )
        }
        Spacer(Modifier.height(8.dp))
        // round389: 导入进度 + 过程显示 (用户: 与 RVC 设置里模型导入一样) —
        // miuix LinearProgressIndicator + 阶段文本, 与 ModelsMiuix 同款
        if (state.importing) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.defaultColors(
                    MiuixTheme.colorScheme.surfaceContainer,
                    MiuixTheme.colorScheme.onSurface,
                ),
            ) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    top.yukonga.miuix.kmp.basic.LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = state.importStage,
                        fontSize = 13.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }
        // round386: 校验失败提示 (坏模型不再假成功 — RVC 页同款判定的错误出口)
        state.importError?.let { err ->
            Text(
                text = err,
                fontSize = 13.8.sp,
                color = Color(0xFFD03050),
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            )
        }
    }
}

/**
 * F0 来源内联展开式选择 (round529) — GlassDropdownPreference 弹层依赖 Scaffold
 * popupHost 宿主, OOBE 场景不可靠 (round528 实测弹不出); 改内联展开 (点行下方
 * 展开两选项, 选中收起) = 样式选择卡片同款交互, 不依赖任何弹层宿主, 100% 可显示。
 */
@Composable
private fun F0SourceInlineSelector(
    builtinSelected: Boolean,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        colors = CardDefaults.defaultColors(
            MiuixTheme.colorScheme.surfaceContainer,
            MiuixTheme.colorScheme.onSurface,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressFeedbackClick { expanded = !expanded }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = MiuixIcons.Symbol.Folder.toImageVector(),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = MiuixTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(text = stringResource(R.string.f0_source_title), fontSize = 16.sp)
                Text(
                    text = if (builtinSelected) {
                        stringResource(R.string.f0_source_builtin)
                    } else {
                        stringResource(R.string.f0_source_custom)
                    },
                    fontSize = 13.8.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Icon(
                imageVector = MiuixIcons.Symbol.ChevronForward.toImageVector(),
                contentDescription = null,
                modifier = Modifier.graphicsLayer { rotationZ = if (expanded) 90f else 0f },
                tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
            exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
        ) {
            Column {
                F0OptionRow(
                    text = stringResource(R.string.f0_source_builtin),
                    selected = builtinSelected,
                ) {
                    onSelect("builtin")
                    expanded = false
                }
                F0OptionRow(
                    text = stringResource(R.string.f0_source_custom),
                    selected = !builtinSelected,
                ) {
                    onSelect("custom")
                    expanded = false
                }
            }
        }
    }
}

/** 内联选择的选项行 (选中态 = 主色 + 对勾) */
@Composable
private fun F0OptionRow(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressFeedbackClick(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            fontSize = 14.sp,
            color = if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                imageVector = MiuixIcons.Symbol.Ok.toImageVector(),
                contentDescription = null,
                tint = MiuixTheme.colorScheme.primary,
            )
        }
    }
}

/** 模型导入槽行 — 权限条目同形态 (标题 + 尾部 导入/已导入); hint=未导入时的格式小字 */
@Composable
private fun ModelSlotRow(title: String, importedName: String?, hint: String, onImport: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        colors = CardDefaults.defaultColors(
            MiuixTheme.colorScheme.surfaceContainer,
            MiuixTheme.colorScheme.onSurface,
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = MiuixIcons.Symbol.Folder.toImageVector(),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = MiuixTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(text = title, fontSize = 16.sp)
                Text(
                    text = importedName ?: hint,
                    fontSize = 13.8.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Spacer(Modifier.width(8.dp))
            GrantTrailing(
                granted = importedName != null,
                onGrant = onImport,
                grantLabel = stringResource(R.string.oobe_import),
                grantedLabel = stringResource(R.string.oobe_imported),
            )
        }
    }
}

/** 实心圆画笔 (round383): Image+Painter 渲染 = 与关于页 logo (Image+painterResource)
 *  / app 图标 (Icon+painter) 同机制 — background() 填充【不参与】textureBlur 混色,
 *  这是圆钮"一直黑色无混色"的根因; 内容掩码=圆形, 按压方形层问题同时根治。 */
private class CirclePainter(private val color: Color) : androidx.compose.ui.graphics.painter.Painter() {
    override val intrinsicSize: androidx.compose.ui.geometry.Size
        get() = androidx.compose.ui.geometry.Size.Unspecified
    override fun androidx.compose.ui.graphics.drawscope.DrawScope.onDraw() {
        drawCircle(color, radius = size.minDimension / 2f)
    }
}

/**
 * 页面壳 — 开机向导页面骨架 (actionbar + title + content + bottom)。
 * round337: 上下安全区在系统 inset 之上再各加 20dp (以屏幕中心对称)。
 */
@Composable
private fun OobePageShell(
    title: String? = null,
    onBack: (() -> Unit)? = null,
    subtitle: String? = null,
    // round517 (用户: 条款须滑到底才可继续) — 滚动状态可由调用方持有 (到底检测)
    scrollState: androidx.compose.foundation.ScrollState = rememberScrollState(),
    bottomBar: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    // round529 (用户: "其他页都要辉光") — round528 包的 miuix Scaffold 自带
    // containerColor 会盖住 OOBE 辉光背景, 撤销; F0 下拉改内联展开式 (不依赖弹层宿主)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(top = 20.dp, bottom = 20.dp),
    ) {
        // 动作栏: 56dp 高, 40dp 返回图标, 20dp 水平边距 (provision_actionbar_layout)
        if (onBack != null) {
            Row(
                modifier = Modifier
                    .height(56.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = MiuixIcons.Symbol.Back.toImageVector(),
                    contentDescription = null,
                    modifier = Modifier
                        .size(40.dp)
                        .pressFeedbackClick(onClick = onBack),
                    tint = MiuixTheme.colorScheme.onSurface,
                )
            }
        } else {
            Spacer(Modifier.height(16.dp))
        }
        // 标题块: 32sp 居中 + 14sp 副标 (ProvisionPageTitleTextStyle / ProvisionPageSubTitleTextStyle)
        if (title != null || subtitle != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 35.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (title != null) {
                    Text(
                        text = title,
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Normal,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (subtitle != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = subtitle,
                        fontSize = 14.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        Spacer(Modifier.height(30.dp)) // provision_title_padding_bottom
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(horizontal = 20.dp),
            content = content,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = bottomBar,
        )
    }
}

/**
 * 欢迎页 — logo+字标+圆钮 的开机首屏 (错峰入场) + round363 布局:
 *  上权重块(5, 底部对齐: logo) / 字标 / 权重块(1) / 圆钮 / 权重块(3) —
 *  round363 用户: "箭头按钮往下移到屏幕1/3的位置" → 权重 5:1:3 使圆钮中心≈2/3H
 *  (自底 1/3 处), 字标仍在屏幕中心附近 (解: btnCenter=2/3(H−W−70)+W+35≈2H/3+4dp)。
 *  上下安全区 +20dp。错峰入场 (分级延迟 300/420/1340ms);
 *  圆钮 = 混色盘 (round372 术语: 关于页背景混色 textureBlur+logoBlend, 自裁圆
 *  结构见 round377) + 【纯白箭头】(round380: 混色只在盘, glyph 不套), 点击触发放大成屏转场。
 */
@Composable
private fun WelcomePage(actions: OobeActions) {
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }

    val logoScale = remember { Animatable(0.5f) }
    LaunchedEffect(entered) {
        if (entered) {
            logoScale.animateTo(0.95f, tween(440, easing = OobeSinOut))
            logoScale.animateTo(1f, tween(700, easing = OobeCubicOut))
        }
    }
    val logoAlpha by animateFloatAsState(if (entered) 1f else 0f, tween(400, delayMillis = 60), label = "logoA")
    val yBase = with(LocalDensity.current) { 40.dp.toPx() }
    val tName by animateFloatAsState(if (entered) 1f else 0f, tween(700, delayMillis = 420), label = "t2")
    val yName by animateFloatAsState(if (entered) 0f else yBase, tween(800, delayMillis = 420), label = "y2")
    val btnAlpha by animateFloatAsState(if (entered) 1f else 0f, tween(450, delayMillis = 1340), label = "btnA")
    val btnScale by animateFloatAsState(
        if (entered) 1f else 0.9f,
        tween(450, delayMillis = 1340, easing = OobeCubicOut),
        label = "btnS",
    )

    // 随辉光动画混色 (round338/339, 关于页字标同款 textureBlur + logoBlend) —
    // 用于 app 图标/字标/圆钮盘 (round380: 箭头 glyph 纯白不套混色);
    // 术语规则: "混色"=关于页背景混色, 禁 sweepGradient 自造色 (round372)
    val glowBackdrop = LocalOobeGlowBackdrop.current
    val enableBlurGlow = com.example.kernelsustyleuikit.ui.theme.LocalEnableBlur.current
    val isInDark = com.example.kernelsustyleuikit.ui.theme.isInDarkTheme()
    val logoBlend = remember(isInDark) {
        if (isInDark) listOf(
            BlendColorEntry(Color(0xe6a1a1a1), BlurBlendMode.ColorDodge),
            BlendColorEntry(Color(0x4de6e6e6), BlurBlendMode.LinearLight),
            BlendColorEntry(Color(0xff1af500), BlurBlendMode.Lab),
        ) else listOf(
            BlendColorEntry(Color(0xcc4a4a4a), BlurBlendMode.ColorBurn),
            BlendColorEntry(Color(0xff4f4f4f), BlurBlendMode.LinearLight),
            BlendColorEntry(Color(0xff1af200), BlurBlendMode.Lab),
        )
    }
    val glowBlend: Modifier = if (enableBlurGlow && glowBackdrop != null) {
        Modifier.textureBlur(
            backdrop = glowBackdrop,
            shape = RoundedCornerShape(0.dp),
            blurRadius = 150f,
            colors = BlurColors(blendColors = logoBlend),
            contentBlendMode = ComposeBlendMode.DstIn,
            enabled = true,
        )
    } else Modifier

    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 35.dp)
            .padding(top = 20.dp, bottom = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 上半区 (底部对齐): logo — round337b 用户: 欢迎页文字只留 Ty RVC (标题/版本号删除)
        // round363: 权重 1→5 (与中部/底部权重 1:3 配比 → 圆钮中心≈2/3H, 字标仍近屏幕中心)
        Column(
            modifier = Modifier
                .weight(5f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Bottom,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_logo_new),
                contentDescription = null,
                modifier = Modifier
                    .size(96.dp)
                    .graphicsLayer {
                        scaleX = logoScale.value
                        scaleY = logoScale.value
                        alpha = logoAlpha
                    }
                    .then(glowBlend), // round339: app 图标也混色
                tint = MiuixTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(28.dp))
        }

        // 中段: 字标「Ty RVC」(34sp, 落点≈屏幕中心) — round363 布局配比见 KDoc
        Text(
            text = stringResource(R.string.app_name),
            fontSize = 34.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .graphicsLayer { translationY = yName; alpha = tName }
                .then(glowBlend),
        )
        Spacer(Modifier.weight(1f)) // round363: 84dp 固定间距 → 权重间距 (圆钮落 2/3H)
        // 圆钮 (round337 "箭头纯黑"; round363 用户: 下移屏幕1/3 + 加混色 + 反馈更明显);
        // onGloballyPositioned 上报圆心 → OobeScreen 放大成屏转场的圆心锚点
        val anchor = LocalOobeArrowAnchor.current
        Box(
            modifier = Modifier
                .size(70.dp)
                .onGloballyPositioned { c ->
                    anchor.value = c.boundsInRoot().center
                }
                .graphicsLayer {
                    alpha = btnAlpha
                    scaleX = btnScale
                    scaleY = btnScale
                }
                .clip(CircleShape)
                // round363: 反馈更明显 — pressFeedbackClick (SinkFeedback 0.94 +
                // 助手层按压缩放 0.88/变暗 0.78); round384 用户: 动画放慢3倍 (110→330)
                .pressFeedbackClick(pressAnimMs = 330, onClick = actions.onStart),
            contentAlignment = Alignment.Center,
        ) {
            // 盘: 【关于页背景混色】(round372 术语) — round383 根因修正: background()
            // 填充【不参与】textureBlur 的内容掩码/混色 (这就是"一直黑色无混色"的根源),
            // Image/Text 渲染才参与 (app 图标/字标实证) → 盘改【Image(实心圆画笔)+
            // primary 底色 + glowBlend】= 与 app 图标逐项同机制的混色;
            // 内容掩码=圆形 (非方块) → 按压方形层问题同时根治。
            val discColor = MiuixTheme.colorScheme.primary
            androidx.compose.foundation.Image(
                painter = remember(discColor) { CirclePainter(discColor) },
                contentDescription = null,
                modifier = Modifier.matchParentSize().then(glowBlend),
            )
            // glyph: 【纯白置顶, 不套混色】(round380 用户: "箭头还是改成纯白色,
            // 把圆形的按钮改成混色") — 混色只在盘, 箭头保持纯白高对比
            Icon(
                imageVector = MiuixIcons.Symbol.ChevronForward.toImageVector(),
                contentDescription = stringResource(R.string.oobe_start),
                modifier = Modifier.size(30.dp),
                tint = Color.White,
            )
        }

        // 下半区 (权重3): 圆钮中心≈2/3H 的配比块
        Spacer(Modifier.weight(3f))
    }
}

/**
 * 用户协议/条款页 — 白(浅色)/黑(深色)整版底 (放大转场落点) +
 * 可滚条款(13.8sp) + 同意勾选门控 + 底部同意按钮。
 * round517 (用户: "滑动到最底部, 等待5s才能继续") — 滑到底才放行倒计时:
 * reachedBottom (maxValue>0 防未测量误判) → actions.onTermsBottomReached 触发计时;
 * 未到底按钮显示"请滑动阅读至底部"并禁用。
 */
@Composable
private fun TermsPage(state: OobeUiState, actions: OobeActions) {
    var agreed by remember { mutableStateOf(false) }
    val dark = com.example.kernelsustyleuikit.ui.theme.isInDarkTheme()
    val scrollState = rememberScrollState()
    val reachedBottom by remember {
        derivedStateOf { scrollState.maxValue > 0 && !scrollState.canScrollForward }
    }
    LaunchedEffect(reachedBottom) {
        if (reachedBottom) actions.onTermsBottomReached()
    }
    // 内容入场淡入 (round338 转场顺序②: 板层先实, 内容后淡入; round347 拉长缓和)
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val contentAlpha by animateFloatAsState(
        if (entered) 1f else 0f, tween(340), label = "termsEnterAlpha",
    )
    Box(Modifier.fillMaxSize()) {
        // 白(浅色)/黑(深色)整版 — 欢迎页黑圆钮放大成屏的落点 (round337)
        Box(
            Modifier
                .fillMaxSize()
                .background(if (dark) Color.Black else Color.White),
        )
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = contentAlpha },
        ) {
        OobePageShell(
            title = stringResource(R.string.disclaimer_title),
            onBack = actions.onBack,
            scrollState = scrollState,
            bottomBar = {
                TextButton(
                    text = stringResource(R.string.oobe_decline),
                    indication = SinkFeedback(), // round343 按压反馈
                    onClick = actions.onDecline,
                )
                Spacer(Modifier.weight(1f))
                Button(
                    // round521: 滑到底仍是可点门槛 (倒计时已改进页即走)
                    onClick = { if (state.lockRemaining <= 0 && agreed && reachedBottom) actions.onAgree() },
                    enabled = state.lockRemaining <= 0 && agreed && reachedBottom,
                indication = SinkFeedback(), // round343 按压反馈
                    colors = ButtonDefaults.buttonColors(
                        color = Color(0xFF3482FF), // round337b 用户: 同意按钮=蓝色 (HyperOS 蓝)
                        disabledColor = Color(0xFF3482FF).copy(alpha = 0.35f),
                        contentColor = Color.White,
                        disabledContentColor = Color.White.copy(alpha = 0.55f),
                    ),
                ) {
                    Text(
                        text = when {
                            // round517: 未滑到底 → 提示滑动 (倒计时未启动, lockRemaining 恒 5)
                            !reachedBottom -> stringResource(R.string.oobe_terms_scroll_hint)
                            state.lockRemaining > 0 -> {
                                stringResource(R.string.disclaimer_agree_countdown, state.lockRemaining)
                            }
                            else -> stringResource(R.string.disclaimer_agree)
                        },
                        fontSize = 16.sp,
                    )
                }
            },
        ) {
            // 条款正文 = provision_terms_and_statement (列表项底 + 12dp 内边距 + 13.8sp)
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.defaultColors(
                    MiuixTheme.colorScheme.surfaceContainer,
                    MiuixTheme.colorScheme.onSurface,
                ),
            ) {
                Text(
                    text = stringResource(R.string.disclaimer_content),
                    fontSize = 13.8.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(12.dp),
                )
            }
            Spacer(Modifier.height(20.dp)) // provision_page_checkbox_agree_margin_top
            // 同意勾选 (TermsAndStatement checkbox 门控)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = agreed,
                        role = Role.Checkbox,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = SinkFeedback(), // miuix 0.9.5 按压反馈
                        onValueChange = { agreed = it },
                    )
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    state = if (agreed) ToggleableState.On else ToggleableState.Off,
                    onClick = { agreed = !agreed },
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.oobe_terms_check),
                    fontSize = 13.8.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Spacer(Modifier.height(8.dp))
        }
        }
    }
}

/**
 * 权限页 (round337 改版) — 权限名+（可选）, 说明只写权限作用, 无联网行:
 *  麦克风/文件与存储/通知 各一行 (provision_permission_list_item_view 形态) + 底部下一步。
 */
@Composable
private fun PermissionPage(state: OobeUiState, actions: OobeActions) {
    OobePageShell(
        title = stringResource(R.string.oobe_permissions_title),
        onBack = actions.onBack,
        bottomBar = {
            Spacer(Modifier.weight(1f))
            Button(onClick = actions.onContinuePermissions, indication = SinkFeedback()) {
                Text(text = stringResource(R.string.oobe_next), fontSize = 16.sp)
            }
        },
    ) {
        PermissionRow(
            icon = { SymbolPermissionIcon(MiuixIcons.Symbol.Mic.toImageVector()) },
            title = stringResource(R.string.oobe_perm_mic_title),
            desc = stringResource(R.string.oobe_perm_mic_desc),
            trailing = { GrantTrailing(state.micGranted, actions.onRequestMic) },
        )
        PermissionRow(
            icon = { SymbolPermissionIcon(MiuixIcons.Symbol.Folder.toImageVector()) },
            title = stringResource(R.string.oobe_perm_files_title),
            desc = stringResource(R.string.oobe_perm_files_desc),
            // round338: 存储 = 申请所有文件访问权限 (MANAGE_EXTERNAL_STORAGE)
            trailing = { GrantTrailing(state.storageGranted, actions.onRequestStorage) },
        )
        PermissionRow(
            icon = { SymbolPermissionIcon(MiuixIcons.Symbol.Notifications.toImageVector()) },
            title = stringResource(R.string.oobe_perm_notify_title),
            desc = stringResource(R.string.oobe_perm_notify_desc),
            // round338: 通知 = 申请通知权限 (POST_NOTIFICATIONS)
            trailing = { GrantTrailing(state.notifyGranted, actions.onRequestNotify) },
        )
        // 电池白名单 (可选): 加入白名单防实时变声被省电策略中断
        // round428 用户: icon 换中空(描边)电池 — miuix Symbol 无 outline 电池变体 → Canvas 手绘
        PermissionRow(
            icon = { OutlineBatteryIcon() },
            title = stringResource(R.string.oobe_perm_battery_title),
            desc = stringResource(R.string.oobe_perm_battery_desc),
            trailing = { GrantTrailing(state.batteryGranted, actions.onRequestBattery) },
        )
        Spacer(Modifier.height(8.dp))
    }
}

/** 权限尾件 — 已授予=勾+文字, 未授予=申请按钮 (round338 三行统一; round341 文案可换) */
@Composable
private fun GrantTrailing(
    granted: Boolean,
    onGrant: () -> Unit,
    grantLabel: String? = null,
    grantedLabel: String? = null,
) {
    if (granted) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = MiuixIcons.Symbol.Ok.toImageVector(),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MiuixTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = grantedLabel ?: stringResource(R.string.oobe_perm_granted),
                fontSize = 13.8.sp,
                color = MiuixTheme.colorScheme.primary,
            )
        }
    } else {
        TextButton(
            text = grantLabel ?: stringResource(R.string.oobe_perm_grant),
            indication = SinkFeedback(), // round343 按压反馈
            onClick = onGrant,
        )
    }
}

/** 权限条目图标 — miuix Symbol 实心件统一渲染规格 (24dp, primary 着色) */
@Composable
private fun SymbolPermissionIcon(imageVector: androidx.compose.ui.graphics.vector.ImageVector) {
    Icon(
        imageVector = imageVector,
        contentDescription = null,
        modifier = Modifier.size(24.dp),
        tint = MiuixTheme.colorScheme.primary,
    )
}

/**
 * 中空(描边)电池图标 (round428 用户: 电池白名单卡片 icon 换中空电池;
 * round429 用户: 缩小至与其他卡片 icon 视觉同尺寸 — Symbol 件字形在 24dp 框内有内边距,
 * 手绘件满框显大 → 0.72× 居中缩放对齐)。
 * miuix Symbol 0.9.5-rc06 无 outline/描边电池变体 (仅 Battery、BatteryNew10~100
 * Normal/Charging、BatteryPowerSavingMode 实心件) → 依 OOBE 前端不引安卓图标库约定,
 * 用 Compose Canvas 手绘: 圆角矩形壳体描边 + 右侧极柱描边, 不填充 (纯中空)。
 */
@Composable
private fun OutlineBatteryIcon() {
    val strokeColor = MiuixTheme.colorScheme.primary
    Canvas(modifier = Modifier.size(24.dp)) {
        val w = size.width / 24f
        val h = size.height / 24f
        withTransform({ scale(0.72f, 0.72f, center) }) {
            val stroke = Stroke(width = 2f * w)
            // 壳体: 圆角矩形描边 (右侧留极柱位)
            drawRoundRect(
                color = strokeColor,
                topLeft = Offset(1.5f * w, 6f * h),
                size = Size(17f * w, 12f * h),
                cornerRadius = CornerRadius(3f * w, 3f * h),
                style = stroke,
            )
            // 极柱: 右侧小圆角竖条描边
            drawRoundRect(
                color = strokeColor,
                topLeft = Offset(20f * w, 9.5f * h),
                size = Size(2.5f * w, 5f * h),
                cornerRadius = CornerRadius(1f * w, 1f * h),
                style = stroke,
            )
        }
    }
}

/** 权限条目 — provision_permission_list_item_view (标题+尾部图标, 垂直居中, 列表项底) */
@Composable
private fun PermissionRow(
    icon: @Composable () -> Unit,
    title: String,
    desc: String,
    trailing: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        colors = CardDefaults.defaultColors(
            MiuixTheme.colorScheme.surfaceContainer,
            MiuixTheme.colorScheme.onSurface,
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            icon()
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(text = title, fontSize = 16.sp) // TextAppearance.PreferenceList 量级
                Text(
                    text = desc,
                    fontSize = 13.8.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

@Composable
private fun SatisfiedMark() {
    Icon(
        imageVector = MiuixIcons.Symbol.Ok.toImageVector(),
        contentDescription = null,
        modifier = Modifier.size(18.dp),
        tint = MiuixTheme.colorScheme.primary,
    )
}

/** 外观页 — provision_basic_settings: 单选条目 (picker_btn_radio) + 底部下一步 */
@Composable
private fun AppearancePage(state: OobeUiState, actions: OobeActions) {
    OobePageShell(
        title = stringResource(R.string.oobe_appearance_title),
        onBack = actions.onBack,
        subtitle = stringResource(R.string.oobe_appearance_desc),
        bottomBar = {
            Spacer(Modifier.weight(1f))
            Button(onClick = actions.onContinueAppearance, indication = SinkFeedback()) {
                Text(text = stringResource(R.string.oobe_next), fontSize = 16.sp)
            }
        },
    ) {
        ModeRow(
            name = "Miuix",
            desc = stringResource(R.string.oobe_mode_miuix_desc),
            selected = state.uiMode == UiMode.Miuix,
            onClick = { actions.onSelectUiMode(UiMode.Miuix) },
        )
        ModeRow(
            name = "Material 3",
            desc = stringResource(R.string.oobe_mode_m3_desc),
            selected = state.uiMode == UiMode.Material,
            onClick = { actions.onSelectUiMode(UiMode.Material) },
        )
        Spacer(Modifier.height(8.dp))
    }
}

/** 单选条目 — provision_item_list_item_view + picker_btn_radio (RadioButton 尾置);
 *  round341 去说明; round398 用户: 恢复说明 (名称在上/描述在下, 截图同款双行) */
@Composable
private fun ModeRow(name: String, desc: String, selected: Boolean, onClick: () -> Unit) {
    val colorScheme = MiuixTheme.colorScheme
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        colors = CardDefaults.defaultColors(
            colorScheme.surfaceContainer,
            colorScheme.onSurface,
        ),
        pressFeedbackType = PressFeedbackType.Sink, // miuix 0.9.5 选中按压反馈
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    fontSize = 16.sp,
                    color = if (selected) colorScheme.primary else colorScheme.onSurface,
                )
                Text(
                    text = desc,
                    fontSize = 13.sp,
                    color = colorScheme.onSurfaceVariantSummary,
                )
            }
            RadioButton(selected = selected, onClick = onClick)
        }
    }
}

/**
 * 完成页 (round342 用户改版) — 「一切就绪」标题带辉光混色; 删圆箭头钮与导入说明文案;
 * 底部【混色长横「开始使用」按钮】= 放大/展开转场入口 (点击 → miuix SpringEngine
 * 非线性白(浅色)/黑(深色)屏展开全屏 → 主页)。
 */
@Composable
private fun CongratulationPage(actions: OobeActions) {
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val scale by animateFloatAsState(
        if (entered) 1f else 1.3f,
        animationSpec = tween(619, easing = OobeSinOut),
        label = "enterHomeScale",
    )
    val alpha by animateFloatAsState(
        if (entered) 1f else 0f,
        animationSpec = tween(230, delayMillis = 60),
        label = "enterHomeAlpha",
    )

    // 随辉光动画混色 (round338/339) — 与欢迎页同款 textureBlur + logoBlend
    val glowBackdrop = LocalOobeGlowBackdrop.current
    val enableBlurGlow = com.example.kernelsustyleuikit.ui.theme.LocalEnableBlur.current
    val isInDark = com.example.kernelsustyleuikit.ui.theme.isInDarkTheme()
    val logoBlend = remember(isInDark) {
        if (isInDark) listOf(
            BlendColorEntry(Color(0xe6a1a1a1), BlurBlendMode.ColorDodge),
            BlendColorEntry(Color(0x4de6e6e6), BlurBlendMode.LinearLight),
            BlendColorEntry(Color(0xff1af500), BlurBlendMode.Lab),
        ) else listOf(
            BlendColorEntry(Color(0xcc4a4a4a), BlurBlendMode.ColorBurn),
            BlendColorEntry(Color(0xff4f4f4f), BlurBlendMode.LinearLight),
            BlendColorEntry(Color(0xff1af200), BlurBlendMode.Lab),
        )
    }
    val glowBlend: Modifier = if (enableBlurGlow && glowBackdrop != null) {
        Modifier.textureBlur(
            backdrop = glowBackdrop,
            shape = RoundedCornerShape(0.dp),
            blurRadius = 150f,
            colors = BlurColors(blendColors = logoBlend),
            contentBlendMode = ComposeBlendMode.DstIn,
            enabled = true,
        )
    } else Modifier

    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 35.dp)
            .padding(top = 20.dp, bottom = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 中部: 对勾 + 「一切就绪」标题 (带混色, round342) — 导入说明文案已删
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    this.alpha = alpha
                },
            ) {
                Icon(
                    imageVector = MiuixIcons.Symbol.Ok.toImageVector(),
                    contentDescription = null,
                    modifier = Modifier
                        .size(72.dp)
                        .then(glowBlend),
                    tint = MiuixTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(24.dp))
                Text(
                    text = stringResource(R.string.oobe_done_title),
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.then(glowBlend), // round342: 标题混色
                )
            }
        }

        // 底部 (地板): 混色长横「开始使用」按钮 — 展开转场入口 (圆心锚点=按钮中心)。
        // round346: 透明 Button 会盖住背景混色层 (round345 版混色不可见) → 改【欢迎页
        // 圆钮同款 Box 结构】: 混色底+白字置顶, pressFeedbackClick 点按反馈 — 混色与文字皆在
        val anchor = LocalOobeArrowAnchor.current
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { c ->
                    anchor.value = c.boundsInRoot().center
                }
                .pressFeedbackClick(pressAnimMs = 330, onClick = actions.onFinish), // round384: 放慢3倍
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .matchParentSize()
                    .clip(RoundedCornerShape(ButtonDefaults.CornerRadius))
                    // round347: 底色改黑 — 蓝底吃掉混色 (blendModes 在亮底近乎无感,
                    // 黑底才显影, 与欢迎盘实证一致)
                    .background(Color.Black)
                    .then(glowBlend),
            )
            Text(
                text = stringResource(R.string.oobe_finish),
                fontSize = 16.sp,
                color = Color.White,
                modifier = Modifier.padding(vertical = 14.dp),
            )
        }
    }
}
