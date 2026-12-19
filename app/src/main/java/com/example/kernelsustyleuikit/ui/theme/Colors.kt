package com.example.kernelsustyleuikit.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

val keyColorOptions = listOf(
    Color(0xFFF44336).toArgb(),
    Color(0xFFE91E63).toArgb(),
    Color(0xFF9C27B0).toArgb(),
    Color(0xFF673AB7).toArgb(),
    Color(0xFF3F51B5).toArgb(),
    Color(0xFF2196F3).toArgb(),
    Color(0xFF00BCD4).toArgb(),
    Color(0xFF009688).toArgb(),
    Color(0xFF4FAF50).toArgb(),
    Color(0xFFFFEB3B).toArgb(),
    Color(0xFFFFC107).toArgb(),
    Color(0xFFFF9800).toArgb(),
    Color(0xFF795548).toArgb(),
    Color(0xFF607D8F).toArgb(),
    Color(0xFFFF9CA8).toArgb(),
)

/**
 * round459: 键色→标签资源 单一来源 (此前 ColorPaletteScreenMiuix 持 16 项标签清单与
 * listOf(0)+keyColorOptions 位置配对, 与 z 噪声档位同病=漂移温床)。未知值回退"默认"标签。
 * 新增键色必须在此补映射 — KeyColorLabelMappingTest 的互异断言会抓漏 (漏=两色同标签)。
 */
fun keyColorLabelRes(value: Int): Int = when (value) {
    Color(0xFFF44336).toArgb() -> com.example.kernelsustyleuikit.R.string.color_red
    Color(0xFFE91E63).toArgb() -> com.example.kernelsustyleuikit.R.string.color_pink
    Color(0xFF9C27B0).toArgb() -> com.example.kernelsustyleuikit.R.string.color_purple
    Color(0xFF673AB7).toArgb() -> com.example.kernelsustyleuikit.R.string.color_deep_purple
    Color(0xFF3F51B5).toArgb() -> com.example.kernelsustyleuikit.R.string.color_indigo
    Color(0xFF2196F3).toArgb() -> com.example.kernelsustyleuikit.R.string.color_blue
    Color(0xFF00BCD4).toArgb() -> com.example.kernelsustyleuikit.R.string.color_cyan
    Color(0xFF009688).toArgb() -> com.example.kernelsustyleuikit.R.string.color_teal
    Color(0xFF4FAF50).toArgb() -> com.example.kernelsustyleuikit.R.string.color_green
    Color(0xFFFFEB3B).toArgb() -> com.example.kernelsustyleuikit.R.string.color_yellow
    Color(0xFFFFC107).toArgb() -> com.example.kernelsustyleuikit.R.string.color_amber
    Color(0xFFFF9800).toArgb() -> com.example.kernelsustyleuikit.R.string.color_orange
    Color(0xFF795548).toArgb() -> com.example.kernelsustyleuikit.R.string.color_brown
    Color(0xFF607D8F).toArgb() -> com.example.kernelsustyleuikit.R.string.color_blue_grey
    Color(0xFFFF9CA8).toArgb() -> com.example.kernelsustyleuikit.R.string.color_sakura
    else -> com.example.kernelsustyleuikit.R.string.settings_key_color_default
}
