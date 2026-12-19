// Adapted from compose-miuix-ui example (IosLiquidGlassNavigationBar) — Apache 2.0.
//
// round471 (用户: "把悬浮底栏的实现也借鉴 KSU 去, 三种悬浮底栏都是; 动效和模糊也要"):
// 以 KernelSU Manager 新版 FloatingBottomBar (D:\DSH_work\ksu_ref2) 为基底整套移植 —
//   动效: 选中内容滑进胶囊 / 拖动起手跳 tab / rubber-band 回弹 / 阻尼拖拽 / InteractiveHighlight
//   模糊: drawBackdrop(vibrancy+blur+lens) + combinedBackdrop 双层采样 + onDrawFront 边光
//   边光: 重力倾斜量化驱动 rim 高光转向 (rememberDeviceTilt)
//   语义: Tab role/selected/键盘激活/focusable
// 三态 = KSU 全套的减法: 液态玻璃(样式玻璃+液态玻璃开)=全套; 平玻璃(玻璃+液态玻璃关)
// =减 lens 折射; 素色(样式默认)=减玻璃质感 (KSU non-blur 形态 + blur 保留可见模糊,
//  round470 用户: "液态玻璃关闭下底栏模糊也没了")。
// 保留 round469/470 语义: 选中胶囊着色 Monet 门控 (开=强调色 / 关=灰半透明);
// 全玻璃 + Monet 关 = 滑动按钮透明 (纯折射, 不染色不 tint)。

package com.example.kernelsustyleuikit.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.launch
import com.example.kernelsustyleuikit.ui.component.liquid.InnerShadow
import com.example.kernelsustyleuikit.ui.component.liquid.innerShadow
import com.example.kernelsustyleuikit.ui.component.liquid.lens
import com.example.kernelsustyleuikit.ui.component.liquid.rememberCombinedBackdrop
import com.example.kernelsustyleuikit.ui.component.liquid.vibrancy
import com.example.kernelsustyleuikit.ui.component.miuix.animation.DampedDragAnimation
import com.example.kernelsustyleuikit.ui.component.miuix.animation.InteractiveHighlight
import com.example.kernelsustyleuikit.ui.theme.ColorMode
import com.example.kernelsustyleuikit.ui.theme.LocalColorMode
import com.example.kernelsustyleuikit.ui.theme.isInDarkTheme
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.material.EdgeLightSource
import top.yukonga.miuix.kmp.material.EdgePeak
import top.yukonga.miuix.kmp.material.EdgeStroke
import top.yukonga.miuix.kmp.material.drawEdgeStroke
import top.yukonga.miuix.kmp.material.sensor.rememberDeviceTilt
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

val LocalFloatingBottomBarTabScale = staticCompositionLocalOf { { 1f } }

// round471: KSU 同款边缘高光 (rim 随重力转向; 基准光位沿用 KSU LIGHT_REF 体系)
private val iosIndicatorSpecular = EdgeStroke(
    width = 1.dp,
    bevel = 2.dp,
    color = Color.White.copy(alpha = 0.12f),
    primary = EdgeLightSource(0.5f, -0.3f, -0.05f),
    secondary = EdgeLightSource(0.5f, 0.8f, -0.5f, intensity = 0.4f),
    peak = EdgePeak.Dual,
)

// The reference point used by the EdgeStroke shader.
private const val LIGHT_REF_X = 0.5f
private const val LIGHT_REF_Y = 0.7f
private const val GRAVITY_DIR_THRESHOLD_SQ = 0.01f // |g_xy| > 0.1, ≈6° tilt
private const val GRAVITY_ANGLE_STEP_RAD = (3.0 * PI / 180.0).toFloat()

/** round471 (KSU 移植): 重力方向量化 — 传感器噪声不连续跳光 */
@Composable
private fun rememberQuantizedGravityAngle(): State<Float> {
    val tiltState = rememberDeviceTilt()
    return remember(tiltState) {
        derivedStateOf {
            val tilt = tiltState.value
            val magnitudeSquared = tilt.gravityX * tilt.gravityX + tilt.gravityY * tilt.gravityY
            if (magnitudeSquared > GRAVITY_DIR_THRESHOLD_SQ) {
                (atan2(tilt.gravityY, tilt.gravityX) / GRAVITY_ANGLE_STEP_RAD).roundToInt() * GRAVITY_ANGLE_STEP_RAD
            } else {
                (-PI / 2).toFloat()
            }
        }
    }
}

/** round471 (KSU 移植): rim 高光随重力旋转 (clockwise offset) */
@Composable
private fun rememberGravityRotatedHighlight(
    base: EdgeStroke,
    extraDegrees: Float,
): State<EdgeStroke> {
    val angle = rememberQuantizedGravityAngle()
    return remember(angle, base, extraDegrees) {
        derivedStateOf {
            val rad = angle.value + (extraDegrees * PI / 180.0).toFloat()
            base.copy(primary = base.primary.copy(x = LIGHT_REF_X + cos(rad), y = LIGHT_REF_Y + sin(rad)))
        }
    }
}

/** round471 (KSU 移植): tab 项 — Tab 语义/键盘激活/焦点; scale 由胶囊按压进度驱动 */
@Composable
fun RowScope.FloatingBottomBarItem(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val scale = LocalFloatingBottomBarTabScale.current
    Column(
        modifier
            .semantics(mergeDescendants = true) {
                this.selected = selected
                role = Role.Tab
                onClick {
                    onClick()
                    true
                }
            }
            .onKeyEvent { event ->
                val activationKey = event.key == Key.Enter ||
                        event.key == Key.NumPadEnter || event.key == Key.Spacebar
                if (activationKey) {
                    if (event.type == KeyEventType.KeyUp) onClick()
                    true
                } else false
            }
            .focusable()
            .fillMaxHeight()
            .weight(1f)
            .graphicsLayer {
                val scale = scale()
                scaleX = scale
                scaleY = scale
            },
        verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content
    )
}

/**
 * 悬浮底栏 (round471 KSU 全套移植, 三态):
 *  - glassStyle=true + isBlurEnabled=true  = 液态玻璃 (KSU isBlurEnabled 全套: vibrancy+blur+lens)
 *  - glassStyle=true + isBlurEnabled=false = 平玻璃 (减 lens 折射, 保留 blur)
 *  - glassStyle=false                      = 素色磨砂 (减玻璃质感, blur+表面色; round470)
 * isBlurEnabled 语义 = 液态玻璃折射特效开关 (lens/vibrancy), 背景模糊为底栏基础效果。
 */
@Composable
fun FloatingBottomBar(
    modifier: Modifier = Modifier,
    selectedIndex: Int,
    onSelected: (index: Int) -> Unit,
    backdrop: Backdrop,
    tabsCount: Int,
    glassStyle: Boolean = true,
    isBlurEnabled: Boolean = true,
    content: @Composable RowScope.((Int) -> Unit) -> Unit
) {
    val isInDark = isInDarkTheme()
    val pillShape = remember { CircleShape }
    val accentColor = MiuixTheme.colorScheme.primary
    val tabContentColor = MiuixTheme.colorScheme.onSurface
    val surfaceContainer = MiuixTheme.colorScheme.surfaceContainer
    // round469/470: 选中胶囊着色 Monet 门控 (开=强调色 / 关=灰); 全玻璃+Monet 关=按钮透明
    val pillTintAccent = ColorMode.fromValue(LocalColorMode.current).isMonet
    val indicatorTint = if (pillTintAccent) accentColor else Color.Gray
    val fullGlass = glassStyle && isBlurEnabled
    // round495 (PillVisibilityContractTest AMOLED 实测): 纯黑背景下玻璃态表面过淡
    // (0.4 叠黑=0%)。AMOLED 下基底改 surfaceContainerHighest (miuix 亮一阶);
    // 玻璃态另由白边光兜底可见
    val amoled = ColorMode.fromValue(LocalColorMode.current).isAmoled
    val containerBase = if (amoled) MiuixTheme.colorScheme.surfaceContainerHighest else surfaceContainer
    // round472 (用户: "外观代码直接全抄得了") — 容器色严格 KSU 原值: blur 态 0.4 /
    // non-blur 态不透明; 三态=KSU 两分支的减法 (平玻璃=blur 分支减 lens)
    val containerColor = when {
        fullGlass -> containerBase.copy(0.4f)   // KSU blur 态
        glassStyle -> containerBase.copy(0.4f)  // 平玻璃 (blur 分支减 lens)
        else -> containerBase                   // 素色 = KSU non-blur 原样
    }

    val tabsBackdrop = rememberLayerBackdrop()
    val density = LocalDensity.current
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val animationScope = rememberCoroutineScope()

    var tabWidthPx by remember { mutableFloatStateOf(0f) }
    var totalWidthPx by remember { mutableFloatStateOf(0f) }

    val offsetAnimation = remember { Animatable(0f) }
    val rubberBandPx = with(density) { 4.dp.toPx() }
    val panelOffset by remember(rubberBandPx) {
        derivedStateOf {
            if (totalWidthPx == 0f) {
                0f
            } else {
                val fraction = (offsetAnimation.value / totalWidthPx).fastCoerceIn(-1f, 1f)
                rubberBandPx * fraction.sign * EaseOut.transform(abs(fraction))
            }
        }
    }

    var currentIndex by remember { mutableIntStateOf(selectedIndex) }
    val onSelectedUpdated by rememberUpdatedState(onSelected)

    /** round471 (KSU 移植): 触点 x → tab 索引 (拖动起手即跳转到按下的 tab) */
    fun indexAt(positionX: Float): Int {
        if (tabWidthPx == 0f) return currentIndex
        val horizontalPaddingPx = with(density) { 4.dp.toPx() }
        val logicalX = if (isLtr) positionX else totalWidthPx - positionX
        return ((logicalX - horizontalPaddingPx) / tabWidthPx)
            .toInt()
            .coerceIn(0, tabsCount - 1)
    }

    val dampedDragAnimation = remember(animationScope, tabsCount, density, isLtr) {
        DampedDragAnimation(
            animationScope = animationScope,
            initialValue = selectedIndex.toFloat(),
            valueRange = 0f..(tabsCount - 1).toFloat(),
            visibilityThreshold = 0.001f,
            initialScale = 1f,
            pressedScale = 78f / 56f,
            canDrag = { offset ->
                offset.x in 0f..totalWidthPx
            },
            onDragStarted = { position ->
                updateValue(indexAt(position.x).toFloat())
            },
            onDragStopped = {
                val targetIndex = targetValue.roundToInt().coerceIn(0, tabsCount - 1)
                if (currentIndex != targetIndex) {
                    currentIndex = targetIndex
                    onSelectedUpdated(targetIndex)
                }
                updateValue(targetIndex.toFloat())
                animationScope.launch {
                    offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f))
                }
            },
            onDragCancelled = {
                updateValue(currentIndex.toFloat())
                animationScope.launch {
                    offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f))
                }
            },
            onDrag = { _, dragAmount ->
                if (tabWidthPx > 0f && dragAmount.x != 0f) {
                    updateValue(
                        (targetValue + dragAmount.x / tabWidthPx * if (isLtr) 1f else -1f)
                            .fastCoerceIn(0f, (tabsCount - 1).toFloat()),
                    )
                    animationScope.launch {
                        offsetAnimation.snapTo(offsetAnimation.value + dragAmount.x)
                    }
                }
            }
        )
    }

    LaunchedEffect(selectedIndex) {
        if (currentIndex != selectedIndex) {
            currentIndex = selectedIndex
            dampedDragAnimation.animateToValue(selectedIndex.toFloat())
        }
    }

    /** round471 (KSU 移植): 点击/键盘激活 tab — 索引校验 + 动画滑动 */
    fun activateTab(index: Int) {
        if (index !in 0 until tabsCount) return
        if (currentIndex != index) {
            currentIndex = index
            onSelectedUpdated(index)
        }
        dampedDragAnimation.animateToValue(index.toFloat())
    }

    val interactiveHighlight = remember(animationScope, tabWidthPx, dampedDragAnimation) {
        InteractiveHighlight(
            animationScope = animationScope,
            position = { size, _ ->
                Offset(
                    if (isLtr) (dampedDragAnimation.value + 0.5f) * tabWidthPx + panelOffset
                    else size.width - (dampedDragAnimation.value + 0.5f) * tabWidthPx + panelOffset,
                    size.height / 2f
                )
            }
        )
    }

    val baseHighlight = rememberGravityRotatedHighlight(iosIndicatorSpecular, extraDegrees = -45f)
    val pillHighlight = rememberGravityRotatedHighlight(iosIndicatorSpecular, extraDegrees = 90f)

    val combinedBackdrop = rememberCombinedBackdrop(backdrop, tabsBackdrop)

    Box(
        modifier = modifier.width(IntrinsicSize.Min),
        contentAlignment = Alignment.CenterStart
    ) {
        Row(
            Modifier
                .onGloballyPositioned { coords ->
                    totalWidthPx = coords.size.width.toFloat()
                    val contentWidthPx = totalWidthPx - with(density) { 8.dp.toPx() }
                    tabWidthPx = (contentWidthPx / tabsCount).coerceAtLeast(0f)
                }
                .selectableGroup()
                .graphicsLayer { translationX = panelOffset }
                .dropShadow(
                    shape = pillShape,
                    shadow = Shadow(
                        radius = 10.dp,
                        color = Color.Black,
                        alpha = if (isInDark) 0.2f else 0.1f,
                    ),
                )
                .then(
                    if (fullGlass) {
                        // 液态玻璃: KSU 全套 (vibrancy+blur+lens, padding 扩采样区)
                        Modifier.drawBackdrop(
                            backdrop = backdrop,
                            shape = { pillShape },
                            effects = {
                                padding = maxOf(padding, 40.dp.toPx())
                                vibrancy()
                                blur(4.dp.toPx(), 4.dp.toPx())
                                lens(
                                    refractionHeight = 24.dp.toPx(),
                                    refractionAmount = 24.dp.toPx(),
                                )
                            },
                            layerBlock = {
                                val width = size.width.coerceAtLeast(1f)
                                val s = lerp(1f, 1f + 16.dp.toPx() / width, dampedDragAnimation.pressProgress)
                                scaleX = s
                                scaleY = s
                            },
                            onDrawSurface = { drawRect(containerColor) },
                            onDrawFront = { drawEdgeStroke(pillShape, baseHighlight.value, 0.75f) },
                        )
                    } else if (glassStyle) {
                        // 平玻璃: KSU blur 分支减 lens (其余原样: vibrancy+blur+边光+layerBlock)
                        Modifier.drawBackdrop(
                            backdrop = backdrop,
                            shape = { pillShape },
                            effects = {
                                padding = maxOf(padding, 40.dp.toPx())
                                vibrancy()
                                blur(4.dp.toPx(), 4.dp.toPx())
                            },
                            layerBlock = {
                                val width = size.width.coerceAtLeast(1f)
                                val s = lerp(1f, 1f + 16.dp.toPx() / width, dampedDragAnimation.pressProgress)
                                scaleX = s
                                scaleY = s
                            },
                            onDrawSurface = { drawRect(containerColor) },
                            onDrawFront = { drawEdgeStroke(pillShape, baseHighlight.value, 0.6f) },
                        )
                    } else {
                        // 素色: KSU non-blur 原样 (不透明 background)
                        Modifier.background(containerColor, pillShape)
                    }
                )
                .then(
                    if (fullGlass || glassStyle) {
                        interactiveHighlight.modifier.then(interactiveHighlight.gestureModifier)
                    } else Modifier
                )
                // round472 (用户: "底栏直接无法触摸了") — 根因: 拖拽手势漏挂主 Row
                // (KSU 原文主 Row 末尾恒有 dampedDragAnimation.modifier, tab 点击=
                // 拖拽手势的 onDragStarted(indexAt) 按下跳转, 无 clickable)
                .then(dampedDragAnimation.modifier)
                .height(64.dp)
                .padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompositionLocalProvider(LocalContentColor provides tabContentColor) {
                content(::activateTab)
            }
        }

        // round471 (KSU 移植): 全玻璃态的选中内容副本 — tint(Monet 门控) + 折射采样源;
        // Monet 关 = 原色 (round470 滑动按钮透明化: 不 tint 灰)
        if (fullGlass) {
            CompositionLocalProvider(
                LocalFloatingBottomBarTabScale provides {
                    lerp(1f, 1.2f, dampedDragAnimation.pressProgress)
                },
                LocalContentColor provides (if (pillTintAccent) indicatorTint else tabContentColor),
            ) {
                Row(
                    Modifier
                        .clearAndSetSemantics {}
                        .alpha(0f)
                        .layerBackdrop(tabsBackdrop)
                        .graphicsLayer { translationX = panelOffset }
                        .drawBackdrop(
                            backdrop = backdrop,
                            shape = { pillShape },
                            effects = {
                                padding = maxOf(padding, 40.dp.toPx())
                                vibrancy()
                                blur(4.dp.toPx(), 4.dp.toPx())
                                lens(
                                    refractionHeight = 24.dp.toPx(),
                                    refractionAmount = 24.dp.toPx(),
                                )
                            },
                            onDrawSurface = { drawRect(containerColor) },
                        )
                        .then(interactiveHighlight.modifier)
                        .height(56.dp)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    content = { content(::activateTab) }
                )
            }
        }

        if (tabWidthPx > 0f) {
            val tabWidthDp = with(density) { tabWidthPx.toDp() }
            if (fullGlass) {
                // 滑动按钮 (全玻璃): KSU 玻璃透镜 — combinedBackdrop 双层采样 + 随速形变;
                // round470 (用户: 全玻璃+Monet 关 → 按钮透明) — 染色仅 Monet 开时画
                // round500 (用户: "滑动按钮触摸跟随有问题, 会自己回到最左边") — 根因:
                // 滑动按钮节点的 onDragStarted 拿到的是【节点局部坐标】(x∈[0,tabWidth]),
                // 喂给 indexAt 全宽网格 → coerce 到 0。[修] 手势统一收归主 Row
                // (局部坐标=全宽, indexAt 正确; tap=drag 特例仍跳 tab), 按钮不再挂拖拽
                Box(
                    Modifier
                        .padding(horizontal = 4.dp)
                        .graphicsLayer {
                            val progressOffset = dampedDragAnimation.value * tabWidthPx
                            translationX = if (isLtr) progressOffset + panelOffset else -progressOffset + panelOffset
                        }
                        .drawBackdrop(
                            backdrop = combinedBackdrop,
                            shape = { pillShape },
                            effects = {
                                val progress = dampedDragAnimation.pressProgress
                                lens(
                                    refractionHeight = 10.dp.toPx() * progress,
                                    refractionAmount = 14.dp.toPx() * progress,
                                    depthEffect = true,
                                    chromaticAberration = 0.5f,
                                )
                            },
                            layerBlock = {
                                scaleX = dampedDragAnimation.scaleX
                                scaleY = dampedDragAnimation.scaleY
                                val velocity = dampedDragAnimation.velocity / 10f
                                scaleX /= 1f - (velocity * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                                scaleY *= 1f - (velocity * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                            },
                            onDrawSurface = {
                                val progress = dampedDragAnimation.pressProgress
                                if (pillTintAccent) {
                                    drawRect(
                                        color = if (!isInDark) Color.Black.copy(alpha = 0.1f) else Color.White.copy(alpha = 0.1f),
                                        alpha = 1f - progress,
                                    )
                                    drawRect(Color.Black.copy(alpha = 0.03f * progress))
                                } else {
                                    // round500 (用户: "玻璃按钮颜色没了") — round470 的纯透明
                                    // 不可辨 → 微表面 4-5% (透明感保留, 胶囊可辨)
                                    drawRect(
                                        color = if (!isInDark) Color.Black.copy(alpha = 0.04f) else Color.White.copy(alpha = 0.05f),
                                        alpha = 1f - progress * 0.5f,
                                    )
                                }
                            },
                            onDrawFront = { drawEdgeStroke(pillShape, pillHighlight.value, dampedDragAnimation.pressProgress) },
                        )
                        .innerShadow(shape = pillShape) {
                            InnerShadow(
                                radius = 8.dp * dampedDragAnimation.pressProgress,
                                color = Color.Black.copy(alpha = 0.15f),
                                alpha = dampedDragAnimation.pressProgress,
                            )
                        }
                        .height(56.dp)
                        .width(tabWidthDp)
                )
            } else {
                // 滑动按钮 (平玻璃/素色): round504 (用户: 图1 重影/错位) — KSU non-blur 的
                // "内容滑动 Row"副本机制在本 app 运行时错位 (副本与主 Row 不同步=重影),
                // 稳定优先删副本: 胶囊=纯色块, 选中 tab 内容由主 Row 天然透出 (无重影)
                // (round469/483 Monet 门控: 开=强调色 15% / 关=灰 25%)
                Box(
                    Modifier
                        .padding(horizontal = 4.dp)
                        .graphicsLayer {
                            val progressOffset = dampedDragAnimation.value * tabWidthPx
                            translationX = if (isLtr) progressOffset + panelOffset else -progressOffset + panelOffset
                        }
                        .clip(pillShape)
                        // round483 (PillVisibilityContractTest 实测): 灰 15% 深色下胶囊隐形
                        // (亮度差 1% < 2%) → Monet 关灰胶囊浓度 15%→25%; 强调色胶囊 15% 不变
                        .background(indicatorTint.copy(alpha = if (pillTintAccent) 0.15f else 0.25f), pillShape)
                        .height(56.dp)
                        .width(tabWidthDp),
                )
            }
        }
    }
}
