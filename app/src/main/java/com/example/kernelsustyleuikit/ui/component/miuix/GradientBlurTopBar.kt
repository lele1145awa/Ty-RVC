package com.example.kernelsustyleuikit.ui.component.miuix

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassTopAppBar

/**
 * round514 (用户: "先把顶栏的所有代码从 ksu 那里搬过来留一个比较干净的头再
 * 继续修改") — 顶栏基线回归 KSU 原式: 直接 GlassTopAppBar(progressiveBlur=true),
 * 顶栏渐进模糊带 = miuix 内建 ProgressiveTopAppBarBand (curve 0.6 / radius 32dp /
 * 内建 scrim 0.56→0 / bandActive 门控), 无任何自绘/魔改。
 *
 * 本文件只是各屏 KSU 式 private TopBar 的公共薄壳 (KSU 各屏同款 GlassTopAppBar
 * 调用), 历史魔改 (TopBarProgressiveBand 自绘带 / TopBarScrimBrush 自绘 scrim /
 * redrawAnchor / blurCaptureAnchor) 已全部移除 — 后续修改从此干净基线做小改动。
 *
 * backdrop=null (模糊开关关) 时由 GlassTopAppBar 自身回退纯色形态 (KSU 同)。
 */
@Composable
fun GradientBlurTopBar(
    title: String,
    scrollBehavior: ScrollBehavior,
    backdrop: LayerBackdrop?,
    isContentScrolled: Boolean,
    navigationIcon: @Composable (() -> Unit)? = null,
) {
    GlassTopAppBar(
        title = title,
        isContentScrolled = isContentScrolled,
        backdrop = backdrop,
        scrollBehavior = scrollBehavior,
        progressiveBlur = true,
        expandable = !com.example.kernelsustyleuikit.ui.util.shouldShowSplitPane(),
        navigationIcon = navigationIcon ?: {},
    )
}
