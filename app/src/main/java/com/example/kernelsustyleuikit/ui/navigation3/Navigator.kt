package com.example.kernelsustyleuikit.ui.navigation3

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation3.runtime.NavKey
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * Simple navigation helper that owns a back stack (androidx.navigation3 NavKey).
 * Supports push/replace/pop/popUntil + per-request-key result flows.
 * 栈用 snapshot 状态 (mutableStateListOf), NavDisplay 才能观察到导航变更。
 */
@Immutable
class Navigator(initial: List<NavKey>) {

    private val stack = mutableStateListOf<NavKey>().apply { addAll(initial) }
    private val resultBus = mutableMapOf<String, MutableSharedFlow<Any>>()

    val backStack: List<NavKey> get() = stack

    /** 幂等 push: 同一 key 已在栈中则跳过 (防双击双推) */
    fun push(key: NavKey) {
        if (key !in stack) stack.add(key)
    }

    fun replace(key: NavKey) {
        if (stack.isNotEmpty()) stack[stack.size - 1] = key else stack.add(key)
    }

    fun pop(): Boolean {
        if (stack.size <= 1) return false
        stack.removeAt(stack.size - 1)
        return true
    }

    fun popUntil(predicate: (NavKey) -> Boolean) {
        while (stack.size > 1 && !predicate(stack[stack.size - 1])) {
            stack.removeAt(stack.size - 1)
        }
    }

    fun current(): NavKey? = stack.lastOrNull()

    fun backStackSize(): Int = stack.size

    // ---- 结果流 (同 requestKey 双向收发) ----
    fun <T : Any> results(requestKey: String): SharedFlow<T> = ensureChannel(requestKey) as SharedFlow<T>

    suspend fun <T : Any> sendResult(requestKey: String, result: T) {
        ensureChannel(requestKey).emit(result)
    }

    fun clearResult(requestKey: String) {
        ensureChannel(requestKey).tryEmit(PlaceholderClear)
    }

    private fun ensureChannel(requestKey: String): MutableSharedFlow<Any> =
        resultBus.getOrPut(requestKey) { MutableSharedFlow(extraBufferCapacity = 8) }

    private object PlaceholderClear
}

val LocalNavigator = staticCompositionLocalOf<Navigator> {
    error("No Navigator provided")
}

@Composable
fun rememberNavigator(startRoute: NavKey): Navigator {
    // round437: 栈入 SavedState — 修复"预测性返回开关触发 activity.recreate() 后
    // 子页被弹回父页"(Navigator 只 remember 时重建即丢栈)。routeName → Route 单例还原。
    val routesByName = remember(startRoute) {
        Route.All.associateBy { it.routeName }
    }
    val saver = remember(startRoute, routesByName) {
        Saver<Navigator, ArrayList<String>>(
            save = { ArrayList(it.backStack.mapNotNull { key -> (key as? Route)?.routeName }) },
            restore = { names ->
                val restored: List<NavKey> = names.mapNotNull { routesByName[it] }
                Navigator(restored.ifEmpty { listOf(startRoute) })
            },
        )
    }
    return rememberSaveable(saver = saver) { Navigator(listOf(startRoute)) }
}
