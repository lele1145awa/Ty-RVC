package com.example.kernelsustyleuikit.data.repository

interface SettingsRepository {
    var uiMode: String
    var checkUpdate: Boolean
    var themeMode: Int
    var miuixMonet: Boolean
    var keyColor: Int
    var colorStyle: String
    var colorSpec: String
    var enablePredictiveBack: Boolean
    var enableBlur: Boolean
    var enableFloatingBottomBar: Boolean
    var enableFloatingBottomBarBlur: Boolean
    /** round437: 悬浮底栏样式 (0=默认素色胶囊 1=iOS液态玻璃胶囊) */
    var floatingBottomBarStyle: Int
    var navigationRailExpanded: Boolean
    var pageScale: Float
    var disclaimerAccepted: Boolean
    var oobeCompleted: Boolean
    // 推理设置 (Plan B 速度-质量旋钮)
    var inferChunkT: Int
    var livePreferStability: Boolean
    var inferBackend: String
    var inferFp16: String
    var inferBurst: Boolean
    var inferOutputSampleRate: Int
    // round520 (设置项补齐): 响度跟随/线程数/变调/边缘填充/提取后释放
    var inferRmsMixRate: Float
    var inferCpuThreads: Int
    var inferF0UpKey: Int
    var inferPadSec: Float
    var inferReleaseExtractor: Boolean
}
