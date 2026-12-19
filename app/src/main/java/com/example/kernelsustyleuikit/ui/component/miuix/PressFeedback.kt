package com.example.kernelsustyleuikit.ui.component.miuix

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import top.yukonga.miuix.kmp.utils.SinkFeedback
import top.yukonga.miuix.kmp.utils.pressable

/**
 * miuix 0.9.5-rc06 反馈体系 (round343, 用户: "他们的选中态反馈动画是miuix新版本的"):
 * 新版调用 = 【pressable 管按压指示 + clickable 只管点击】—
 * pressable 带 TAP_INDICATION_DELAY 延迟指示 (HyperOS 点按手感: 区分点按/滚动,
 * rc06 内部 Card/Checkbox/RadioButton 同体系), 反馈 = SinkFeedback (按压缩小 0.94;
 * 想要按压倾斜换 TiltFeedback)。
 * 旧写法 clickable(interactionSource, indication = SinkFeedback(), onClick) 视觉等价
 * 但无延迟节奏 — 全部点击类反馈点统一改走本入口。
 * round363 用户: "把选中态反馈动画改明显一点" — SinkFeedback 0.94 幅度太轻, 叠加
 * 【按压缩放 0.88 + 变暗 0.78 (110ms)】的明显反馈层 (bounds 内独立 graphicsLayer,
 * 与外层入场/按钮缩放乘法叠加, 不互相覆盖)。
 */
@Composable
fun Modifier.pressFeedbackClick(
    enabled: Boolean = true,
    role: Role? = null,
    /** 按压反馈动画时长 (round384 用户: 箭头/开始使用两钮放慢3倍 → 110→330) */
    pressAnimMs: Int = 110,
    onClick: () -> Unit,
): Modifier {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        if (pressed) 0.88f else 1f, tween(pressAnimMs), label = "pressScale",
    )
    val pressAlpha by animateFloatAsState(
        if (pressed) 0.78f else 1f, tween(pressAnimMs), label = "pressAlpha",
    )
    return this
        .graphicsLayer {
            scaleX = pressScale
            scaleY = pressScale
            alpha = pressAlpha
        }
        .pressable(
            interactionSource = src,
            indication = SinkFeedback(),
            enabled = enabled,
            role = role,
        )
        .clickable(
            interactionSource = src,
            indication = null,
            enabled = enabled,
            role = role,
            onClick = onClick,
        )
}
