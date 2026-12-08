package com.purecopy.reader.feature.download

import android.content.Context
import com.purecopy.reader.core.database.DownloadTaskEntity
import com.purecopy.reader.domain.model.ContentType
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 导出任务的持有者。
 *
 * 导出可能跑几十秒，之前挂在下载页的 viewModelScope 上——一离开页面就被取消。
 * 这里用应用级作用域执行，页面只订阅进度，切走也不中断。
 */
@Singleton
class ExportCenter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val exportManager: ExportManager,
) {

    sealed interface State {
        data object Idle : State
        data class Running(val done: Int, val total: Int, val currentName: String, val workTitle: String) : State
        data class Done(val outputs: List<ExportOutput>, val workTitle: String) : State
        data class Failed(val message: String) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    fun start(
        workTitle: String,
        type: ContentType,
        tasks: List<DownloadTaskEntity>,
        format: ExportFormat,
        chaptersPerFile: Int,
        workCover: String,
    ): Boolean {
        if (_state.value is State.Running) return false
        _state.value = State.Running(0, 0, "", workTitle)
        scope.launch {
            runCatching {
                exportManager.exportAll(
                    workTitle = workTitle,
                    type = type,
                    tasks = tasks,
                    format = format,
                    chaptersPerFile = chaptersPerFile,
                    workCover = workCover,
                    onProgress = { done, total, name ->
                        _state.value = State.Running(done, total, name, workTitle)
                    },
                )
            }.onSuccess { outputs ->
                _state.value = State.Done(outputs, workTitle)
            }.onFailure { err ->
                _state.value = State.Failed(err.localizedMessage ?: "导出失败")
            }
        }
        return true
    }

    fun dismiss() {
        if (_state.value !is State.Running) _state.value = State.Idle
    }
}
