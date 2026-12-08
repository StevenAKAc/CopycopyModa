package com.purecopy.reader.core.ui

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 全局横幅控制器。
 *
 * 为什么不是直接下发 [SnackbarHostState]：
 * 页面里用 `LaunchedEffect { host.showSnackbar(...) }` 时，这个挂起调用属于**页面自己的作用域**，
 * 一旦切走页面，协程被取消、Snackbar 立刻消失——这正是「倒计时暂停/重来」的根因。
 * 所以这里把「显示」这件事交给根 Scaffold 持有的进程级作用域，页面只负责发起。
 */
class AppSnackbarController(
    val state: SnackbarHostState,
    private val scope: CoroutineScope,
) {
    fun show(message: String, duration: SnackbarDuration = SnackbarDuration.Short) {
        if (message.isBlank()) return
        scope.launch { state.showSnackbar(message = message, duration = duration) }
    }
}

val LocalAppSnackbar = staticCompositionLocalOf<AppSnackbarController> {
    error("LocalAppSnackbar 未提供：请在根 Scaffold 里用 CompositionLocalProvider 注入")
}
