package com.example.kernelsustyleuikit.ui.component.material

import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * M3 无限循环( indeterminate )波浪线进度条 (round428 用户: "M3 进度条改成无限重复波浪线进度条,
 * 波浪线移动速度不变")。
 *
 * API 选型 (javap 实证 material3 1.5.0 androidx.compose.material3.WavyProgressIndicatorKt):
 *  · determinate 重载: LinearWavyProgressIndicator(progress: () -> Float, …)
 *    (内部 LinearDeterminateWavelength, 波形随业务进度推进);
 *  · indeterminate 重载: LinearWavyProgressIndicator(modifier, …)【无 progress 参数】
 *    (内部 rememberInfiniteTransition + LinearIndeterminate*AnimationSpec 无限往返,
 *    波长默认 LinearIndeterminateWavelength, 波速=组件内置恒速, 与业务进度无关)。
 *
 * 1.5.0 实际存在无 progress 参数的 indeterminate 重载 → 直接用它, 无需 rememberInfiniteTransition
 * 循环驱动 progress 0→1 的兜底方案; 波速即组件内置恒速 (相对此前用法不变)。
 * 转换进度(ConvertMaterial)与模型导入进度(ModelsMaterial)两个使用点统一走本封装。
 */
@Composable
fun IndeterminateWavyProgress(modifier: Modifier = Modifier) {
    LinearWavyProgressIndicator(modifier = modifier)
}
