package com.example.kernelsustyleuikit.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/**
 * OOBE 完成后主界面入场 (round338, 用户: "先放大到白屏或者黑屏, 再使主页所有元素由下到上
 * 淡入转场动画入场"): [LocalHomeEntrance]=true 时, 主页元素按【由下到上】级联淡入+上浮
 * (最底元素先入, 每级 90ms 错峰, 520ms cubicOut)。false 时零开销直出 (常规进 Home 不播)。
 */
val LocalHomeEntrance = staticCompositionLocalOf { false }

/** 主页元素入场修饰 (index=自上而下序号, total=元素总数; 由下到上 → delay=(total-1-index)*90ms) */
@Composable
fun Modifier.homeEntrance(index: Int, total: Int): Modifier {
    if (!LocalHomeEntrance.current) return this
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val p by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(
            durationMillis = 520,
            delayMillis = (total - 1 - index) * 90, // 由下到上: 底部元素 delay=0 最先
        ),
        label = "homeEnter$index",
    )
    val density = LocalDensity.current
    return this.graphicsLayer {
        alpha = p
        translationY = (1f - p) * with(density) { 28.dp.toPx() } // 上浮 28dp
    }
}
