package com.example.kernelsustyleuikit.ui.util

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurBlendMode
import top.yukonga.miuix.kmp.blur.BlurColors
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * round399/436: backdrop 记忆 (模糊开关关闭时为 null → 各消费方回退纯色形态)。
 * LocalPageBackdrop (round436, KSU 主题页移植): 页面级 backdrop 供玻璃组件
 * (GlassDropdownPreference 等) 采样。
 */
val LocalPageBackdrop = compositionLocalOf<LayerBackdrop?> { null }

@Composable
fun rememberBlurBackdrop(enableBlur: Boolean): LayerBackdrop? {
    // round514: 与 KSU BlurExt.kt 逐字一致 (isRuntimeShaderSupported 门控 + 先铺
    // surface 底色再录制: 透明录制层会使卡片圆角半透明边缘出 premultiplied fringe
    // = 彩色裂隙/块状截断, round513 定位)
    if (!enableBlur || !isRuntimeShaderSupported()) return null
    return rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)
}

/**
 * 无模糊回退壳 (blur 关闭时包住内容, 与带模糊形态同布局)。
 *
 * round470 (用户: "悬浮底栏关闭下其他设置怎么调底栏模糊没了") — 根因: round436 简化时
 * 本壳是【空 Box 从不画模糊】, NavigationBar(color=Transparent) 因此永远透出无模糊内容,
 * "模糊"开关怎么调都无效。[修] backdrop 就位时真画背景模糊 (blur + 半透明表面),
 * 与悬浮底栏同款 drawBackdrop 路径。
 */
@Composable
fun BlurredBar(
    backdrop: LayerBackdrop?,
    blurActive: Boolean = true, // 兼容旧调用点 (本项目悬浮底栏模糊扩展)
    content: @Composable () -> Unit,
) {
    if (backdrop != null && blurActive) {
        // onDrawSurface 是绘制阶段 lambda (非 @Composable) — 主题取色须在组合期完成
        val surfaceColor = MiuixTheme.colorScheme.surface
        Box(
            modifier = Modifier
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { RectangleShape },
                    effects = { blur(24.dp.toPx(), 24.dp.toPx()) },
                    onDrawSurface = { drawRect(surfaceColor.copy(alpha = 0.72f)) },
                ),
        ) { content() }
    } else {
        Box(modifier = Modifier) { content() }
    }
}
