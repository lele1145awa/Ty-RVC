package com.example.kernelsustyleuikit.ui.util

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.utils.overScrollVertical

@Composable
internal fun rememberTopBarOverlap(listState: LazyListState, scrollBehavior: ScrollBehavior, hasList: Boolean = true) =
    remember(listState, scrollBehavior, hasList) {
        derivedStateOf {
            (hasList && listState.canScrollBackward) || scrollBehavior.state.overscrollOffset < -1f
        }
    }

@Composable
internal fun Modifier.overScrollTopAppBar(scrollBehavior: ScrollBehavior): Modifier {
    val state = scrollBehavior.state
    val onOffsetChanged: (Float) -> Unit = remember(state) { { state.overscrollOffset = it } }
    return overScrollVertical(onOffsetChanged = onOffsetChanged)
}

/**
 * round515 (用户: "把关于页回弹动画模糊修一下") — 回弹模糊跟随锚 (KSU 干净基线上的
 * 小改动)。回弹是 OverscrollNode placement 级平移 (合成层 transform), 既不触发
 * backdrop 录制层重录也不触发内建渐进带重采样 → 模糊冻结。本锚在绘制期读
 * visualContentOffset (= contentOffset + overscrollOffset, 均 snapshot state,
 * 弹性位移经 overScrollTopAppBar 写入 overscrollOffset): 变化即 invalidateDraw →
 * 整条 draw 链重跑 (capture 重录 + 模糊带重采样 → 回弹跟随)。
 * 用法: capture Box (layerBackdrop 之前) 与 topBar 外层 Box 各挂一处 (双锚)。
 */
internal fun Modifier.blurFollowAnchor(state: () -> Unit): Modifier =
    this.drawWithContent {
        state()
        drawContent()
    }
