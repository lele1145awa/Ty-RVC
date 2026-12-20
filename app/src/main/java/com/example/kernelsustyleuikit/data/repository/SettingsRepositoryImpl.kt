package com.example.kernelsustyleuikit.data.repository

import android.content.Context
import androidx.core.content.edit
import com.example.kernelsustyleuikit.ui.theme.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import com.example.kernelsustyleuikit.templateApp
import com.example.kernelsustyleuikit.ui.UiMode

class SettingsRepositoryImpl : SettingsRepository {

    private val prefs by lazy {
        templateApp.getSharedPreferences("settings", Context.MODE_PRIVATE)
    }

    override var uiMode: String
        get() = prefs.getString("ui_mode", UiMode.DEFAULT_VALUE) ?: UiMode.DEFAULT_VALUE
        set(value) = prefs.edit { putString("ui_mode", value) }

    override var checkUpdate: Boolean
        get() = prefs.getBoolean("check_update", true)
        set(value) = prefs.edit { putBoolean("check_update", value) }

    override var themeMode: Int
        get() = prefs.getInt("color_mode", 0)
        set(value) = prefs.edit { putInt("color_mode", value) }

    override var miuixMonet: Boolean
        get() = prefs.getBoolean("miuix_monet", false)
        set(value) = prefs.edit { putBoolean("miuix_monet", value) }

    override var keyColor: Int
        get() = prefs.getInt("key_color", 0)
        set(value) = prefs.edit { putInt("key_color", value) }

    override var colorStyle: String
        get() = prefs.getString("color_style", PaletteStyle.TonalSpot.name) ?: PaletteStyle.TonalSpot.name
        set(value) = prefs.edit { putString("color_style", value) }

    override var colorSpec: String
        get() = prefs.getString("color_spec", ColorSpec.SpecVersion.Default.name) ?: ColorSpec.SpecVersion.Default.name
        set(value) = prefs.edit { putString("color_spec", value) }

    override var enablePredictiveBack: Boolean
        get() = prefs.getBoolean("enable_predictive_back", false)
        set(value) = prefs.edit { putBoolean("enable_predictive_back", value) }

    override var enableBlur: Boolean
        get() = prefs.getBoolean("enable_blur", true)
        set(value) = prefs.edit { putBoolean("enable_blur", value) }

    override var enableFloatingBottomBar: Boolean
        // round516 (用户: "把悬浮底栏开启设为默认") — 默认 true, 覆盖 round437"默认非悬浮"
        get() = prefs.getBoolean("enable_floating_bottom_bar", true)
        set(value) = prefs.edit { putBoolean("enable_floating_bottom_bar", value) }

    override var enableFloatingBottomBarBlur: Boolean
        get() = prefs.getBoolean("enable_floating_bottom_bar_blur", true)
        set(value) = prefs.edit { putBoolean("enable_floating_bottom_bar_blur", value) }

    override var floatingBottomBarStyle: Int
        // round516 (用户: "把样式默认换成玻璃") — 默认 1(玻璃), 覆盖 0.0.197 默认素色胶囊
        get() = prefs.getInt("floating_bottom_bar_style", 1).coerceIn(0, 1)
        set(value) = prefs.edit { putInt("floating_bottom_bar_style", value.coerceIn(0, 1)) }

    override var navigationRailExpanded: Boolean
        get() = prefs.getBoolean("navigation_rail_expanded", true)
        set(value) = prefs.edit { putBoolean("navigation_rail_expanded", value) }

    override var pageScale: Float
        get() = prefs.getFloat("page_scale", 1.0f)
        set(value) = prefs.edit { putFloat("page_scale", value) }

    override var disclaimerAccepted: Boolean
        get() = prefs.getBoolean("disclaimer_accepted", false)
        set(value) = prefs.edit { putBoolean("disclaimer_accepted", value) }

    /**
     * OOBE 完成标志 (round329 首启向导)。
     * 【键缺失 = 0.0.98 及以前的老安装】→ 以"免责已同意"视为 OOBE 完成 (迁移, 老用户不重看);
     * OOBE 开始时会显式写 false (防"免责同意后中途退出"被迁移逻辑跳过剩余步骤)。
     */
    override var oobeCompleted: Boolean
        get() = if (prefs.contains("oobe_completed")) {
            prefs.getBoolean("oobe_completed", false)
        } else {
            prefs.getBoolean("disclaimer_accepted", false)
        }
        set(value) = prefs.edit { putBoolean("oobe_completed", value) }

    // ---- 推理设置 (Plan B 速度-质量旋钮) ----

    /** 分块帧数: 128/256/512, 越小延迟越低 */
    override var inferChunkT: Int
        get() = prefs.getInt("infer_chunk_t", 256)
        set(value) = prefs.edit { putInt("infer_chunk_t", value) }

    override var livePreferStability: Boolean
        get() = prefs.getBoolean("live_prefer_stability", false)
        set(value) = prefs.edit { putBoolean("live_prefer_stability", value) }

    /** 默认 CPU；HTP 不可用时回退 CPU。 */
    override var inferBackend: String
        get() {
            val saved = prefs.getString("infer_backend", "cpu") ?: "cpu"
            return if (saved == "htp" &&
                com.example.kernelsustyleuikit.engine.QnnRuntimePack.readyDir(templateApp) == null
            ) "cpu" else saved
        }
        set(value) = prefs.edit { putString("infer_backend", value) }

    /** fp16: ""=默认(不传键) | "1"=强制开 | "0"=强制关 (0.0.32 实测传键可能有性能代价, 默认不传) */
    override var inferFp16: String
        get() = prefs.getString("infer_fp16", "") ?: ""
        set(value) = prefs.edit { putString("infer_fp16", value) }

    /** burst 性能模式 (htp_performance_mode=burst) */
    override var inferBurst: Boolean
        get() = prefs.getBoolean("infer_burst", true)
        set(value) = prefs.edit { putBoolean("infer_burst", value) }

    /** 输出采样率: 0=原生(跟随模型), 否则为重采样目标 Hz */
    override var inferOutputSampleRate: Int
        get() = prefs.getInt("infer_out_sr", 0)
        set(value) = prefs.edit { putInt("infer_out_sr", value) }

    // ---- round520 (设置项补齐, 用户批令): 响度跟随/线程数/变调/边缘填充/提取后释放 ----

    /** 响度跟随强度 0..1 (0=关; WebUI rms_mix_rate 同义, 默认 0.25) */
    override var inferRmsMixRate: Float
        get() = prefs.getFloat("infer_rms_mix_rate", 0.25f).coerceIn(0f, 1f)
        set(value) = prefs.edit { putFloat("infer_rms_mix_rate", value.coerceIn(0f, 1f)) }

    /** CPU 线程数 (ORT intra-op): 0=自动(核心数 2-8), 否则 1..8 */
    override var inferCpuThreads: Int
        get() = prefs.getInt("infer_cpu_threads", 0).coerceIn(0, 8)
        set(value) = prefs.edit { putInt("infer_cpu_threads", value.coerceIn(0, 8)) }

    /** 变调半音: -20..+20 (男声转女声约 +12, 负值降调; round524 扩幅 ±20; round528 默认+12) */
    override var inferF0UpKey: Int
        get() = prefs.getInt("infer_f0_upkey", 12).coerceIn(-20, 20)
        set(value) = prefs.edit { putInt("infer_f0_upkey", value.coerceIn(-20, 20)) }

    /** 边缘填充秒数: 输入/输出两端反射 pad (减轻首尾失真) */
    override var inferPadSec: Float
        get() = prefs.getFloat("infer_pad_sec", 0.5f).coerceIn(0f, 1f)
        set(value) = prefs.edit { putFloat("infer_pad_sec", value.coerceIn(0f, 1f)) }

    /** 特征提取后释放会话 (内存优化, round442; 默认开保持既有行为) */
    override var inferReleaseExtractor: Boolean
        get() = prefs.getBoolean("infer_release_extractor", true)
        set(value) = prefs.edit { putBoolean("infer_release_extractor", value) }
}
