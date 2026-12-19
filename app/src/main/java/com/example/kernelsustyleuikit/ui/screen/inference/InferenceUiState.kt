package com.example.kernelsustyleuikit.ui.screen.inference

import androidx.compose.runtime.Immutable

/** 选项常量: UI index ↔ 存储值 (顺序必须与 labels 一致) */
val CHUNK_T_OPTIONS = listOf(128, 256, 512)
// round316: cpu提到首位 — WHOLE-F160判定(cos0.01703)后cpu为默认且排第一, htp标注异常
val BACKEND_OPTIONS = listOf("cpu", "htp")
val FP16_OPTIONS = listOf("", "1", "0") // 默认(不传键) / 强制开 / 强制关
val OUTPUT_SR_OPTIONS = listOf(0, 16000, 32000, 44100, 48000) // 0 = 原生(跟随模型)

/**
 * round460: 后端/fp16 标签单一来源 — RvcMiuix/RvcMaterial 此前各持一份位置配对清单
 * (注释自认"顺序须与 BACKEND_OPTIONS 一致" = 漂移温床, 与 z 档位/键色同病)。
 * 未知值回退安全默认标签; UiOrderCouplingContractTest 互异断言抓漏。
 */
fun backendLabel(value: String): String = when (value) {
    // round473 (用户: 可选项就 CPU/NPU 两个, "NPU (HTP)" 挪下方小字)
    "htp" -> "NPU"
    else -> "CPU"
}

fun fp16LabelRes(value: String): Int = when (value) {
    "1" -> com.example.kernelsustyleuikit.R.string.infer_fp16_on
    "0" -> com.example.kernelsustyleuikit.R.string.infer_fp16_off
    else -> com.example.kernelsustyleuikit.R.string.infer_fp16_default
}

@Immutable
data class InferenceUiState(
    val chunkT: Int = 256,
    val backend: String = "htp", // round530 (用户: 默认 NPU, 不支持自动回退 CPU; round316 曾默认 cpu)
    val fp16: String = "",
    val burst: Boolean = true,
    val outputSampleRate: Int = 0,
    // round520 (设置项补齐): 响度跟随/线程数/变调/边缘填充/提取后释放
    val rmsMixRate: Float = 0.25f,
    val cpuThreads: Int = 0,
    val f0UpKey: Int = 12, // round528 (用户: 默认+12, 男声转女声档)
    val padSec: Float = 0.5f,
    val releaseExtractor: Boolean = true,
    val livePreferStability: Boolean = false,
) {
    val chunkTIndex: Int
        get() = CHUNK_T_OPTIONS.indexOf(chunkT).coerceAtLeast(0)

    val backendIndex: Int
        get() = BACKEND_OPTIONS.indexOf(backend).coerceAtLeast(0)

    val fp16Index: Int
        get() = FP16_OPTIONS.indexOf(fp16).coerceAtLeast(0)

    val outputSrIndex: Int
        get() = OUTPUT_SR_OPTIONS.indexOf(outputSampleRate).coerceAtLeast(0)
}

// round311: InferenceScreenActions 已随"推理设置整页删除"(用户选定) — 其唯一消费方是
// 已删的 InferenceScreen/Material/Miuix; RVC页用自己的 RvcScreenActions
