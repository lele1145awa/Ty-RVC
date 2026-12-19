package com.example.kernelsustyleuikit.ui.navigation3

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * round458: Route.All 手写注册表完整性锁 — 0.0.196 rememberSaveable 导航栈用
 * routeName→Route 单例还原 (rememberNavigator 的 Saver = Route.All.associateBy)。
 * 将来新增 Route 漏登记 All = recreate 后该路由被 mapNotNull【静默丢弃】
 * (预测性返回开关一拨即弹栈), 且无任何报错 — 反射扫描 sealed 嵌套对象与 All 对账:
 * 漏登/改名/重复全红。
 */
class RouteAllCompletenessTest {

    @Test
    fun allRegisteredRoutesCoverEveryRouteSubclass() {
        // sealed 接口的嵌套 data object = Route$X 声明类 (裸 JVM 反射即可, 无需 kotlin-reflect)
        val declared = Route::class.java.declaredClasses
            .filter { Route::class.java.isAssignableFrom(it) && !it.isInterface }
            .map { it.simpleName }
            .toSet()
        assertTrue("反射未扫到足够 Route 子类 (扫描方式失效, 需修复本测), 实际=$declared", declared.size >= 10)
        assertEquals(
            "Route.All 必须覆盖全部 Route (漏登=recreate 丢栈, 预测返回开关一拨即弹)",
            declared,
            Route.All.map { it.routeName }.toSet(),
        )
    }

    @Test
    fun routeNamesAreUniqueAndRestoreToSingletons() {
        val names = Route.All.map { it.routeName }
        assertEquals("routeName 不得重复 (Saver 按名还原)", names.size, names.toSet().size)
        val map = Route.All.associateBy { it.routeName } // = rememberNavigator Saver 的还原表
        for (r in Route.All) {
            assertTrue("还原表必须回到同一单例: ${r.routeName}", map[r.routeName] === r)
        }
    }
}
