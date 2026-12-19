package com.example.kernelsustyleuikit.ui.navigation3

import android.os.Parcel
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Route 的 Parcelable 往返: nav3 后栈保存/恢复走的就是这条路径
 * (系统进程死亡恢复、配置变更) — @Parcelize 生成物的运行时验证。
 * R8 侧 CREATOR keep 由 release 的 configuration.txt 静态审计覆盖; 本测试跑 debug 形态。
 * (JSON 序列化模块不在本工程依赖里 — nav3 实际用 Parcelable, 故不测 JSON 路径。)
 * Robolectric 必须: 裸 JVM 下 Parcel.obtain 走 mockable jar 会抛 "not mocked"。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class RouteRoundtripTest {

    @Test
    fun routesParcelRoundTrip() {
        // 重点: 本项目新增的路由 (Models/Convert) 与模板路由同样走通
        // (Route.Inference 已随推理设置整页删除, round311)
        for (route in listOf<Route>(Route.Convert, Route.Models, Route.Main)) {
            val parcel = Parcel.obtain()
            try {
                parcel.writeParcelable(route, 0)
                parcel.setDataPosition(0)
                @Suppress("DEPRECATION")
                val back = parcel.readParcelable<Route>(Route::class.java.classLoader)
                assertEquals("Parcel 往返失败: $route", route, back)
            } finally {
                parcel.recycle()
            }
        }
    }
}
