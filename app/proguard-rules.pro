# ---- Ty_RVC release (R8) 规则 ----
#
# ONNX Runtime JNI 绑定是 name-based: libonnxruntime4j_jni.so 内含358个
# `Java_ai_onnxruntime_*` 导出符号 (2026-12-07 strings 实测) → 类名与成员名
# 一旦被 R8 改名/剥离, release 运行期第一次调 native 即 UnsatisfiedLinkError。
# 官方 aar 的 proguard.txt 只 keep 了 telemetry 几个类, 不足以覆盖 → 此处全量 keep。
# QNN 插件包 ai.onnxruntime.qnnpluginep (aar 自带, 无 consumer 规则) 被同一条覆盖。
-keep class ai.onnxruntime.** { *; }
