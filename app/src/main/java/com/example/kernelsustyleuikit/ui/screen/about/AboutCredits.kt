package com.example.kernelsustyleuikit.ui.screen.about

import com.example.kernelsustyleuikit.R

/**
 * 「项目引用」名单 (round470: 原「开源许可」更名): 本项目使用或借鉴的开源组件及其
 * 开源协议 (SPDX 标识)。协议均取自各仓库 LICENSE 原文 (GitHub raw/API 核实)。
 * round470 (用户: "卡片下方小字换成开源协议类型, 开源项目名称里的协议类型删了"):
 * 卡片 = 名称(不带协议) + 下方小字(协议类型); 描述字段随之移除。
 * 所有条目均附主页链接, Material / Miuix 双实现共用此数据。
 */
data class CreditInfo(
    val title: String,
    val license: String,
    val url: String,
)

val aboutCredits: List<CreditInfo> = listOf(
    CreditInfo("KernelSU Style UI Kit", "GPL-3.0", "https://github.com/chenaizhang/KernelSU-Style-UI-Kit"),
    CreditInfo("KernelSU Manager", "GPL-3.0", "https://github.com/tiann/KernelSU"),
    CreditInfo("Miuix", "Apache-2.0", "https://github.com/compose-miuix-ui/miuix"),
    // round529 (用户: "避免出现第二个AndroidX") — 原 Jetpack Compose 与 AndroidX
    // 两条同源冗余 (Compose 即 androidx 仓库的一部分) → 合并为一条
    CreditInfo("AndroidX / Jetpack Compose", "Apache-2.0", "https://github.com/androidx/androidx"),
    // round517 (用户: "项目引用要不要加上 Accompanist, Android, AndroidX") — 采纳:
    // Android (AOSP 平台基础); Accompanist 不加 (全项目零引用, 加入即虚假致谢)
    CreditInfo("Android Open Source Project", "Apache-2.0", "https://source.android.com/"),
    CreditInfo("Material Design 3", "CC-BY-4.0", "https://m3.material.io"),
    CreditInfo("ONNX Runtime", "MIT", "https://github.com/microsoft/onnxruntime"),
    CreditInfo("ONNX Runtime QNN EP", "MIT", "https://github.com/onnxruntime/onnxruntime-qnn"),
    CreditInfo("Qualcomm QNN / AI Engine Direct", "Qualcomm 专有许可", "https://www.qualcomm.com/developer/software/qualcomm-ai-engine-direct-sdk"),
    CreditInfo("RVC", "MIT", "https://github.com/RVC-Project/Retrieval-based-Voice-Conversion-WebUI"),
    CreditInfo("MicMask", "GPL-3.0", "https://github.com/Taocrypt/MicMask"),
    CreditInfo("okhttp", "Apache-2.0", "https://github.com/square/okhttp"),
    CreditInfo("commonmark-java", "BSD-2-Clause", "https://github.com/atlassian/commonmark-java"),
    CreditInfo("AOSP HanziToPinyin", "Apache-2.0", "https://android.googlesource.com/platform/frameworks/base"),
    CreditInfo("Ty RVC 对应源码", "GPL-3.0", "https://github.com/lele1145awa/Ty-RVC"),
    CreditInfo("第三方许可证清单", "多许可", "https://github.com/lele1145awa/Ty-RVC/blob/main/app/src/main/assets/licenses/OSS_LICENSES.txt"),
    CreditInfo("AndroidHiddenApiBypass", "Apache-2.0", "https://github.com/LSPosed/AndroidHiddenApiBypass"),
    CreditInfo("MaterialKolor / material-color-utilities", "MIT / Apache-2.0", "https://github.com/jordond/MaterialKolor"),
    CreditInfo("AndroidLiquidGlass", "Apache-2.0", "https://github.com/Kyant0/AndroidLiquidGlass"),
    CreditInfo("mobile-rvc", "MIT", "https://github.com/nasuiyile/mobile-rvc"),
    CreditInfo("Primer github-syntax 高亮主题", "MIT", "https://github.com/primer/github-syntax-light"),
    // round526 (用户: fcpe 内置 APK 法律风险核查) — TorchFCPE 含 bundled 权重
    // fcpe_c_v001 (ONNX/fp16 随包分发), MIT 覆盖仓库内容, 署名义务双侧登记
    CreditInfo("TorchFCPE", "MIT", "https://github.com/CNChTu/FCPE"),
)

/**
 * round433 「感谢名单」: 人物卡 (左头像 / 上 @昵称 / 下 个人空间链接), 点击开链。
 * Material / Miuix 双实现共用此数据。
 */
data class ThanksPerson(
    val name: String,
    val spaceUrl: String,
    val avatarRes: Int,
)

val aboutThanks: List<ThanksPerson> = listOf(
    ThanksPerson("@bilibili_花米花生米", "https://bili2233.cn/OhRiKFx", R.drawable.avatar_thanks_huami),
    ThanksPerson("@bilibili_梦想骑行线", "https://bili2233.cn/aoI9eOQ", R.drawable.avatar_thanks_cycling),
)
