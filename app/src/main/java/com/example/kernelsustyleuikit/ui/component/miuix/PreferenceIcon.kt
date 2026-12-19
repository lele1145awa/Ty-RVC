package com.example.kernelsustyleuikit.ui.component.miuix

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme

/**
 * round478 (goal-bfd3d03e: 外观统一来源) — preference 起始图标统一形态 (主题设置页基准):
 * 22dp + onSurfaceVariantActions 着色。此前 ColorPalette 私有实现 + Rvc/Convert/Models/
 * Settings 各持一套 (6dp 间距 + onBackground) — 四页观感不一致, 现单一来源。
 */
@Composable
fun PreferenceIcon(icon: ImageVector) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        modifier = Modifier.size(22.dp),
        tint = colorScheme.onSurfaceVariantActions,
    )
}
