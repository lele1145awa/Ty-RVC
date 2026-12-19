package com.example.kernelsustyleuikit.ui.component.material

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.example.kernelsustyleuikit.ui.theme.ColorMode
import com.example.kernelsustyleuikit.ui.theme.LocalColorMode

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TonalCard(
    modifier: Modifier = Modifier,
    // round482 (M3CardVisibilityContractTest 实测): surface 系 token 深色下全挤在暗部
    // round482/504 定案 (M3CardVisibilityContractTest 实测): 深色 surface 系挤暗部 → 描边兜底;
    // round504 (用户: 浅色卡片背景仍不可见) — 浅色=surfaceContainerHigh (灰白一阶, 与页面可辨)
    // round506 (用户: "RVC页和设置页的卡片背景 monet 颜色没了") — Monet 开=primaryContainer
    // (Monet 色调卡片); Monet 关=surfaceContainerHigh/surfaceBright + 描边兜底
    containerColor: Color = if ((ColorMode.fromValue(LocalColorMode.current).isMonet || com.example.kernelsustyleuikit.ui.LocalUiMode.current == com.example.kernelsustyleuikit.ui.UiMode.Material))
        MaterialTheme.colorScheme.secondaryContainer
    else if (MaterialTheme.colorScheme.background.luminance() > 0.5f)
        MaterialTheme.colorScheme.surfaceContainerHigh
    else MaterialTheme.colorScheme.surfaceBright,
    contentColor: Color = contentColorFor(containerColor),
    shape: Shape = MaterialTheme.shapes.large,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    content: @Composable () -> Unit,
) {
    val colors = CardDefaults.cardColors(
        containerColor = containerColor,
        contentColor = contentColor,
    )
    // round482: 深色可见性描边 (契约测试锁); round500 (用户: "M3 浅色卡片背景没了")
    // — 浅色下 outlineVariant 偏淡 → outline 40% 加深
    val lightBg = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val cardBorder = BorderStroke(
        1.dp,
        if (lightBg) MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
        else MaterialTheme.colorScheme.outlineVariant,
    )
    when {
        onLongClick != null -> Card(
            modifier = modifier
                .clip(shape)
                .combinedClickable(
                    enabled = enabled,
                    onClick = onClick ?: {},
                    onLongClick = onLongClick,
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                ),
            colors = colors,
            shape = shape,
            border = cardBorder,
        ) { content() }

        onClick != null -> Card(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            colors = colors,
            shape = shape,
            border = cardBorder,
            interactionSource = interactionSource,
        ) { content() }

        else -> Card(
            modifier = modifier,
            colors = colors,
            shape = shape,
            border = cardBorder,
        ) { content() }
    }
}
