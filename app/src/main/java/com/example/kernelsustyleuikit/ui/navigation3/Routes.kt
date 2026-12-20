package com.example.kernelsustyleuikit.ui.navigation3

import android.os.Parcelable
import androidx.navigation3.runtime.NavKey
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.Serializable

/**
 * Type-safe navigation keys for Navigation3.
 * Each destination is a NavKey (data object/data class) and can be saved/restored in the back stack.
 */
sealed interface Route : NavKey, Parcelable {
    /** round437: 栈序列化用稳定名 (rememberSaveable 还原键) */
    val routeName: String get() = this::class.simpleName ?: "Unknown"

    @Parcelize
    @Serializable
    data object Main : Route

    @Parcelize
    @Serializable
    data object Home : Route

    @Parcelize
    @Serializable
    data object Settings : Route

    @Parcelize
    @Serializable
    data object About : Route

    /** round433: 开源许可子页 (关于页 · 开源许可卡片 →) */
    @Parcelize
    @Serializable
    data object Licenses : Route

    /** round433: 感谢名单子页 (关于页 · 开源许可卡片下方) */
    @Parcelize
    @Serializable
    data object Thanks : Route

    /** round518: 用户协议子页 (关于页 · 用户协议卡片 →) */
    @Parcelize
    @Serializable
    data object Terms : Route

    /** round518: 隐私政策子页 (关于页 · 隐私政策卡片 →) */
    @Parcelize
    @Serializable
    data object Privacy : Route

    @Parcelize
    @Serializable
    data object ColorPalette : Route

    @Parcelize
    @Serializable
    data object Models : Route

    // round315: Route.Inference 已删 (用户选"删除整页") — 推理设置五旋钮全在RVC页分区,
    // 该页0.0.86起无入口即孤儿; 常量/InferenceUiState/InferenceViewModel 留在 inference 包共用

    /** RVC设置 (round315父子屏): 变声转换=父(RVC底栏tab落地页), 本路由=其子页 */
    @Parcelize
    @Serializable
    data object RvcSettings : Route

    /** round520: RVC 设置父子页 — 模型管理/转换参数/输出/高级 四子页 */
    @Parcelize
    @Serializable
    data object RvcModels : Route

    @Parcelize
    @Serializable
    data object RvcParams : Route

    @Parcelize
    @Serializable
    data object QnnConsent : Route

    @Parcelize
    @Serializable
    data object RvcOutput : Route

    @Parcelize
    @Serializable
    data object RvcAdvanced : Route

    @Parcelize
    @Serializable
    data object Convert : Route

    @Parcelize
    @Serializable
    data object Permissions : Route

    companion object {
        /**
         * 全部路由单例 — routeName → 实例 还原表。
         * 必须 lazy: @Parcelize/@Serializable data object 的 <clinit> 会触碰 Route.Companion,
         * 立即初始化的 listOf(…) 会赶上对象 INSTANCE 尚未赋值的重入窗口, 捕获到 null。
         */
        val All: List<Route> by lazy {
            listOf(
                Main, Home, Settings, About, Licenses, Thanks, Terms, Privacy,
                ColorPalette, Models, RvcSettings, RvcModels, RvcParams, RvcOutput,
                RvcAdvanced, QnnConsent, Convert, Permissions,
            )
        }
    }
}
