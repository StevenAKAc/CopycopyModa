package com.purecopy.reader.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 应用内的轻量事件总线。
 *
 * 目前只服务一件事：繁简开关切换后，让已经加载好的列表重新取一次数据
 * （转换发生在取数阶段，不重取的话界面不会变）。
 */
object AppEvents {

    private val _t2sVersion = MutableStateFlow(0)
    val t2sVersion: StateFlow<Int> = _t2sVersion.asStateFlow()

    /** 繁简开关变化时调用。 */
    fun bumpT2s() {
        _t2sVersion.value += 1
    }
}
