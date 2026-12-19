package com.example.kernelsustyleuikit.ui.screen.colorpalette

import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuOpen
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Brightness4
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.DesignServices
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Opacity
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Style
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.materialkolor.dynamiccolor.ColorSpec
import com.example.kernelsustyleuikit.R
import com.example.kernelsustyleuikit.ui.component.miuix.ScaleDialog
import com.example.kernelsustyleuikit.ui.theme.AppSettings
import com.example.kernelsustyleuikit.ui.theme.ColorMode
import com.example.kernelsustyleuikit.ui.theme.LocalEnableBlur
import com.example.kernelsustyleuikit.ui.theme.PaletteStyle
import com.example.kernelsustyleuikit.ui.component.miuix.PreferenceIcon
import com.example.kernelsustyleuikit.ui.theme.keyColorOptions
import com.example.kernelsustyleuikit.ui.theme.rememberMiuixThemeController
import com.example.kernelsustyleuikit.ui.util.LocalPageBackdrop
import com.example.kernelsustyleuikit.ui.util.overScrollTopAppBar
import com.example.kernelsustyleuikit.ui.util.rememberBlurBackdrop
import com.example.kernelsustyleuikit.ui.util.shouldShowSplitPane
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SliderDefaults
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun ColorPaletteScreenMiuix(
    state: ColorPaletteUiState,
    actions: ColorPaletteScreenActions,
) {
    val scrollBehavior = MiuixScrollBehavior()
    val enableBlurState = LocalEnableBlur.current
    val backdrop = rememberBlurBackdrop(enableBlurState)
    val uiState = state.uiState
    val wide = shouldShowSplitPane()

    Scaffold(
        topBar = {
            // round514 (用户: "顶栏的所有代码从 ksu 搬过来留一个比较干净的头") —
            // 与 KSU ColorPaletteScreenMiuix TopBar 逐式一致: 渐进带/色调带全内建
            GlassTopAppBar(
                backdrop = backdrop,
                progressiveBlur = true,
                expandable = !wide,
                title = stringResource(R.string.settings_theme),
                navigationIcon = {
                    GlassIconButton(
                        onClick = actions.onBack
                    ) {
                        val layoutDirection = LocalLayoutDirection.current
                        Icon(
                            modifier = Modifier.size(28.dp).graphicsLayer {
                                if (layoutDirection == LayoutDirection.Rtl) scaleX = -1f
                            },
                            imageVector = MiuixIcons.Symbol.ChevronBackward.toImageVector(),
                            contentDescription = null,
                            tint = colorScheme.onBackground
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        popupHost = { },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal)
    ) { innerPadding ->
        val showScaleDialog = rememberSaveable { mutableStateOf(false) }

        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxHeight()
                    .scrollEndHaptic()
                    .overScrollTopAppBar(scrollBehavior)
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = innerPadding,
                overscrollEffect = null,
            ) {
                item(key = "themePreviews") {
                    ThemeModePreviews(state, wide, actions.onSetThemeMode)
                }
                item(key = "themePreferences") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    ) {
                        FollowSystemSetting(state.currentColorMode, actions.onSetThemeMode)
                        SwitchPreference(
                            title = stringResource(id = R.string.settings_monet),
                            checked = uiState.miuixMonet,
                            startAction = { PreferenceIcon(Icons.Rounded.Palette) },
                            onCheckedChange = {
                                actions.onSetMiuixMonet(it)
                            }
                        )

                        AnimatedVisibility(
                            visible = uiState.miuixMonet
                        ) {
                            Column {
                                // round459: 标签↔色值位置配对消除 (keyColorLabelRes 单一来源)
                                val colorValues = listOf(0) + keyColorOptions
                                val colorItems = mutableListOf<String>()
                                for (v in colorValues) {
                                    colorItems.add(stringResource(id = com.example.kernelsustyleuikit.ui.theme.keyColorLabelRes(v)))
                                }
                                GlassDropdownPreference(
                                    backdrop = LocalPageBackdrop.current,
                                                                        title = stringResource(id = R.string.settings_key_color),
                                    items = colorItems,
                                    selectedIndex = colorValues.indexOf(uiState.keyColor).takeIf { it >= 0 } ?: 0,
                                    startAction = { PreferenceIcon(Icons.Rounded.ColorLens) },
                                    onSelectedIndexChange = { index ->
                                        actions.onSetKeyColor(colorValues[index])
                                    }
                                )

                                val styles = PaletteStyle.entries
                                GlassDropdownPreference(
                                    backdrop = LocalPageBackdrop.current,
                                                                        title = stringResource(R.string.settings_color_style),
                                    items = styles.map { it.name },
                                    selectedIndex = state.currentPaletteStyle.ordinal,
                                    startAction = { PreferenceIcon(Icons.Rounded.Style) },
                                    onSelectedIndexChange = { index ->
                                        actions.onSetColorStyle(styles[index].name)
                                    },
                                )

                                val isCmf = false // round436 移植裁剪: Cmf 样式超出本项目 materialkolor 版本
                                val specs = if (isCmf) listOf(ColorSpec.SpecVersion.SPEC_2026)
                                else ColorSpec.SpecVersion.entries.filter { it != ColorSpec.SpecVersion.SPEC_2026 }
                                GlassDropdownPreference(
                                    backdrop = LocalPageBackdrop.current,
                                                                        title = stringResource(R.string.settings_color_spec),
                                    items = specs.map { it.name },
                                    selectedIndex = specs.indexOf(state.currentColorSpec).coerceAtLeast(0),
                                    enabled = !isCmf,
                                    startAction = { PreferenceIcon(Icons.Rounded.DesignServices) },
                                    onSelectedIndexChange = { index ->
                                        actions.onSetColorSpec(specs[index].name)
                                    },
                                )
                            }
                        }
                    }
                }
                item(key = "interface") {
                    ThemeSettingsGroup(R.string.settings_theme_group_interface) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            SwitchPreference(
                                title = stringResource(id = R.string.settings_enable_blur),
                                summary = stringResource(id = R.string.settings_enable_blur_summary),
                                checked = uiState.enableBlur,
                                startAction = { PreferenceIcon(Icons.Rounded.BlurOn) },
                                onCheckedChange = {
                                    actions.onSetEnableBlur(it)
                                }
                            )
                        }
                        var sliderValue by remember(uiState.pageScale) { mutableFloatStateOf(uiState.pageScale) }
                        ArrowPreference(
                            title = stringResource(id = R.string.settings_page_scale),
                            summary = stringResource(id = R.string.settings_page_scale_summary),
                            startAction = { PreferenceIcon(Icons.Rounded.AspectRatio) },
                            endActions = {
                                Text(
                                    text = "${(sliderValue * 100).toInt()}%",
                                    color = colorScheme.onSurfaceVariantActions,
                                    fontSize = textStyles.body2.fontSize,
                                )
                            },
                            onClick = { showScaleDialog.value = true },
                            holdDownState = showScaleDialog.value,
                            bottomAction = {
                                Slider(
                                    value = sliderValue,
                                    onValueChange = { sliderValue = it },
                                    onValueChangeFinished = { actions.onSetPageScale(sliderValue) },
                                    valueRange = 0.8f..1.1f,
                                    showKeyPoints = true,
                                    keyPoints = listOf(0.8f, 0.9f, 1f, 1.1f),
                                    magnetThreshold = 0.01f,
                                    hapticEffect = SliderDefaults.SliderHapticEffect.Step,
                                )
                            },
                        )
                    }
                }
                item(key = "navigation") {
                    ThemeSettingsGroup(R.string.settings_theme_group_navigation) {
                        // round472 (用户: "悬浮底栏卡片效果做成启用 monet 那样, 只有打开了
                        // 这个开关就会自动弹出, 关闭就回去") — 与 Monet 块完全同构:
                        // SwitchPreference + AnimatedVisibility(开关态){Column{}} 自动弹收
                        SwitchPreference(
                            title = stringResource(id = R.string.settings_floating_bottom_bar),
                            summary = stringResource(id = R.string.settings_floating_bottom_bar_summary),
                            checked = uiState.enableFloatingBottomBar,
                            startAction = { PreferenceIcon(Icons.Rounded.Layers) },
                            onCheckedChange = actions.onSetEnableFloatingBottomBar,
                        )
                        AnimatedVisibility(visible = uiState.enableFloatingBottomBar) {
                            Column {                                val bottomBarStyles = listOf(stringResource(R.string.profile_default), "玻璃")
                                GlassDropdownPreference(
                                    backdrop = LocalPageBackdrop.current,
                                                                        title = stringResource(id = R.string.settings_floating_bottom_bar_style),
                                    items = bottomBarStyles,
                                    selectedIndex = uiState.floatingBottomBarStyle.coerceIn(0, 1),
                                    startAction = { PreferenceIcon(Icons.Rounded.Dashboard) },
                                    onSelectedIndexChange = actions.onSetFloatingBottomBarStyle,
                                )

                                // round500 (用户: "把液态玻璃开关做成只有样式选择为玻璃才出现") —
                                // 样式=玻璃 才显示液态玻璃开关 (折射特效仅玻璃样式有意义)
                                AnimatedVisibility(visible = uiState.floatingBottomBarStyle == 1) {
                                    SwitchPreference(
                                        title = stringResource(id = R.string.settings_enable_glass),
                                        summary = stringResource(id = R.string.settings_enable_glass_summary),
                                        checked = uiState.enableFloatingBottomBarBlur,
                                        startAction = { PreferenceIcon(Icons.Rounded.Opacity) },
                                        onCheckedChange = actions.onSetEnableFloatingBottomBarBlur,
                                    )
                                }
                            }
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            SwitchPreference(
                                title = stringResource(id = R.string.settings_enable_predictive_back),
                                summary = stringResource(id = R.string.settings_enable_predictive_back_summary),
                                checked = uiState.enablePredictiveBack,
                                startAction = { PreferenceIcon(Icons.AutoMirrored.Rounded.MenuOpen) },
                                onCheckedChange = actions.onSetEnablePredictiveBack,
                            )
                        }
                    }
                }
                item {
                    Spacer(
                        Modifier.height(
                            WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() +
                                    WindowInsets.captionBar.asPaddingValues().calculateBottomPadding() +
                                    12.dp
                        )
                    )
                }
            }
        }
        ScaleDialog(
            show = showScaleDialog.value,
            onDismissRequest = { showScaleDialog.value = false },
            volumeState = { uiState.pageScale },
            onVolumeChange = actions.onSetPageScale,
        )
    }
}

@Composable
private fun ThemeModePreviews(state: ColorPaletteUiState, wide: Boolean, onSetThemeMode: (Int) -> Unit) {
    val isDark = state.currentColorMode.usesDarkColors()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, top = 8.dp, end = 12.dp, bottom = 12.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ThemeModePreview(
            title = stringResource(R.string.settings_theme_mode_light),
            dark = false,
            wide = wide,
            colors = previewMonetColors(state, dark = false),
            selected = !isDark,
            onClick = { onSetThemeMode(ColorMode.LIGHT.value) },
            modifier = Modifier.weight(1f),
        )
        ThemeModePreview(
            title = stringResource(R.string.settings_theme_mode_dark),
            dark = true,
            wide = wide,
            colors = previewMonetColors(state, dark = true),
            selected = isDark,
            onClick = { onSetThemeMode(ColorMode.DARK.value) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun FollowSystemSetting(mode: ColorMode, onSetThemeMode: (Int) -> Unit) {
    val isDark = mode.usesDarkColors()
    SwitchPreference(
        title = stringResource(R.string.settings_theme_mode_system),
        checked = mode.isSystem,
        startAction = { PreferenceIcon(Icons.Rounded.Brightness4) },
        onCheckedChange = { followSystem ->
            val nextMode = if (followSystem) ColorMode.SYSTEM else if (isDark) ColorMode.DARK else ColorMode.LIGHT
            onSetThemeMode(nextMode.value)
        },
    )
}

@Composable
private fun ColorMode.usesDarkColors(): Boolean = isDark || (isSystem && isSystemInDarkTheme())

@Composable
private fun previewMonetColors(state: ColorPaletteUiState, dark: Boolean): Colors? {
    if (!state.uiState.miuixMonet) return null
    val settings = AppSettings(
        colorMode = if (dark) ColorMode.MONET_DARK else ColorMode.MONET_LIGHT,
        keyColor = state.uiState.keyColor,
        paletteStyle = state.currentPaletteStyle,
        colorSpec = state.currentColorSpec,
    )
    val colors = rememberMiuixThemeController(settings, darkTheme = dark).currentColors()
    return colors
}

/** round437 (用户: miuix 模式主题卡片前加与 m3 模式一样的 icon) */
@Composable
private fun ThemeModePreview(
    title: String,
    dark: Boolean,
    wide: Boolean,
    colors: Colors?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = colorScheme.primary
    Card(
        modifier = modifier.selectable(
            selected = selected,
            interactionSource = null,
            indication = null,
            role = Role.RadioButton,
            onClick = onClick,
        ),
        cornerRadius = 26.dp,
        insideMargin = PaddingValues(bottom = 6.dp),
        colors = CardDefaults.defaultColors(color = Color.Transparent),
    ) {
        ThemeModeIllustration(
            dark = dark,
            wide = wide,
            colors = colors,
            modifier = Modifier
                .fillMaxWidth()
                .squircleBorder(3.dp, if (selected) accent else Color.Transparent, 26.dp)
                .padding(6.dp),
        )
        Text(
            text = title,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            color = if (selected) accent else colorScheme.onSurfaceSecondary,
            style = textStyles.body2,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ThemeModeIllustration(dark: Boolean, wide: Boolean, colors: Colors?, modifier: Modifier = Modifier) {
    val gradient = remember { Brush.verticalGradient(listOf(Color(0xFF406EFF), Color(0xFF55B9FA))) }
    val panelColor = if (dark) Color.Black.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.2f)
    val lineColor = if (dark) Color.White.copy(alpha = 0.35f) else Color(0xFF285ABC).copy(alpha = 0.6f)
    Canvas(
        modifier = modifier
            .aspectRatio(if (wide) 2f else 1f)
            .squircleClip(20.dp),
    ) {
        if (colors == null) drawRect(brush = gradient) else drawRect(color = colors.background)

        val illustrationWidth = size.width * if (wide) 0.7f else 1f
        val start = (size.width - illustrationWidth) / 2f
        val unitX = illustrationWidth / 680f
        val unitY = size.height / 680f
        val cornerUnit = minOf(unitX, unitY)
        repeat(2) { panel ->
            val top = 148f + 208f * panel
            val containerColor = if (panel == 0) colors?.secondaryContainerVariant else colors?.surfaceContainer
            val contentColor = if (panel == 0) colors?.onSecondaryContainerVariant else colors?.onSurfaceContainer
            drawRoundRect(
                color = containerColor ?: panelColor,
                topLeft = Offset(start + 48f * unitX, top * unitY),
                size = Size(584f * unitX, 176f * unitY),
                cornerRadius = CornerRadius(44f * cornerUnit),
            )
            repeat(2) { line ->
                drawRoundRect(
                    color = contentColor ?: lineColor,
                    topLeft = Offset(start + 112f * unitX, (top + 52f + 48f * line) * unitY),
                    size = Size((if (line == 0) 460f else 312f) * unitX, 24f * unitY),
                    cornerRadius = CornerRadius(12f * cornerUnit),
                )
            }
        }
    }
}

@Composable
private fun ThemeSettingsGroup(@StringRes title: Int, content: @Composable ColumnScope.() -> Unit) {
    Column {
        SmallTitle(text = stringResource(title))
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
            content = content,
        )
    }
}
