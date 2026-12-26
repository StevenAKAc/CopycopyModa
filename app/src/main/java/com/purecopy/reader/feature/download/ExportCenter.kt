package com.purecopy.reader.feature.download

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.purecopy.reader.core.database.DownloadTaskEntity
import com.purecopy.reader.core.datastore.AppPreferencesRepository
import com.purecopy.reader.domain.model.ContentType
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 导出任务的持有者。
 *
 * 导出可能跑几十秒，之前挂在下载页的 viewModelScope 上——一离开页面就被取消。
 * 这里用应用级作用域执行，页面只订阅进度；导出完成后的落盘提示也由这里统一持有，
 * 根导航（PureCopyRoot）来弹完成提示框，所以点「后台导出」、甚至切到别的页面后仍能继续，
 * 完成后照样弹出提示；系统通知同样订阅这里的状态显示进度/完成。
 */
@Singleton
class ExportCenter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val exportManager: ExportManager,
    private val prefs: AppPreferencesRepository,
    private val tempStore: ExportTempStore,
) {

    sealed interface State {
        data object Idle : State
        data class Running(
            val done: Int,
            val total: Int,
            val currentName: String,
            val workTitle: String,
            val format: ExportFormat,
            val startedAt: Long,
        ) : State

        /**
         * 打包完成。needsFolder=true 表示成品还留在缓存里，等用户选保存文件夹；
         * false 表示已写入默认文件夹（或已经保存完），只需告知结果。
         */
        data class Done(
            val workTitle: String,
            val message: String,
            val needsFolder: Boolean,
            val format: ExportFormat? = null,
        ) : State

        data class Failed(val workTitle: String, val message: String) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile
    private var pendingOutputs: List<ExportOutput> = emptyList()
    @Volatile
    private var pendingFormat: ExportFormat? = null
    @Volatile
    private var pendingWorkTitle: String = ""
    @Volatile
    private var savingPending: Boolean = false

    fun start(
        workTitle: String,
        type: ContentType,
        tasks: List<DownloadTaskEntity>,
        format: ExportFormat,
        chaptersPerFile: Int,
        workCover: String,
    ): Boolean {
        if (_state.value is State.Running) return false
        // 上一轮还没处理的缓存成品先清掉，避免切换成新导出后遗留
        if (pendingOutputs.isNotEmpty() && !savingPending) discardPendingInternal()
        _state.value = State.Running(0, 0, "", workTitle, format, System.currentTimeMillis())
        scope.launch {
            var outputs: List<ExportOutput>? = null
            try {
                outputs = exportManager.exportAll(
                    workTitle = workTitle,
                    type = type,
                    tasks = tasks,
                    format = format,
                    chaptersPerFile = chaptersPerFile,
                    workCover = workCover,
                    onProgress = { done, total, name ->
                        val cur = _state.value
                        if (cur is State.Running) {
                            _state.value = cur.copy(done = done, total = total, currentName = name)
                        }
                    },
                )
                finishExport(workTitle, outputs, format)
            } catch (e: CancellationException) {
                // 异常取消也要回收已生成的临时成品
                outputs?.let(::releaseOutputs)
                throw e
            } catch (err: Throwable) {
                // exportAll 失败时已自行清理；此处兜底 finishExport 中途出错留下的成品
                outputs?.let(::releaseOutputs)
                discardPendingInternal()
                _state.value = State.Failed(workTitle, err.localizedMessage ?: "导出失败")
            }
        }
        return true
    }

    private suspend fun finishExport(workTitle: String, outputs: List<ExportOutput>, format: ExportFormat) {
        val settings = runCatching { prefs.current() }.getOrNull()
        val defaultUri = settings?.exportDefaultDirUri
            ?.takeIf { settings.exportUseDefaultDir && it.isNotBlank() }
        if (defaultUri != null) {
            val written = writeToTree(Uri.parse(defaultUri), outputs, format)
            releaseOutputs(outputs)
            _state.value = if (written > 0) {
                State.Done(
                    workTitle = workTitle,
                    message = resultMessage(written, outputs, "导出失败：默认文件夹不可写，请重新选择默认路径"),
                    needsFolder = false,
                    format = format,
                )
            } else {
                State.Failed(workTitle, "导出失败：默认文件夹不可写，请重新选择默认路径")
            }
        } else {
            pendingOutputs = outputs
            pendingFormat = format
            pendingWorkTitle = workTitle
            _state.value = State.Done(
                workTitle = workTitle,
                message = "已打包 ${outputs.size} 个文件（共 ${outputs.sumOf { it.chapterCount }} 话），请选择保存文件夹。",
                needsFolder = true,
                format = format,
            )
        }
    }

    /** 把缓存里的成品写入用户选定的目录（SAF）。 */
    fun savePendingToTree(treeUri: Uri) {
        if (savingPending) return
        val outputs = pendingOutputs.takeIf { it.isNotEmpty() } ?: return
        val format = pendingFormat ?: ExportFormat.ZIP
        val workTitle = pendingWorkTitle
        savingPending = true
        scope.launch {
            try {
                val written = writeToTree(treeUri, outputs, format)
                if (written > 0) {
                    releaseOutputs(outputs)
                    pendingOutputs = emptyList()
                    pendingFormat = null
                    pendingWorkTitle = ""
                    _state.value = State.Done(
                        workTitle = workTitle,
                        message = resultMessage(written, outputs, "导出失败：无法写入所选文件夹"),
                        needsFolder = false,
                        format = format,
                    )
                } else {
                    _state.value = State.Done(
                        workTitle = workTitle,
                        message = "导出失败：无法写入所选文件夹，请重新选择。",
                        needsFolder = true,
                        format = format,
                    )
                }
            } finally {
                savingPending = false
            }
        }
    }

    /** 取消待保存的导出：删掉缓存成品并结束提示。 */
    fun cancelPendingSave() {
        if (savingPending) return
        discardPendingInternal()
        if (_state.value is State.Done || _state.value is State.Failed) {
            _state.value = State.Idle
        }
    }

    /** 确认完成提示（需要选文件夹则视为取消待保存）。 */
    fun acknowledge() {
        val st = _state.value
        if (st is State.Done && st.needsFolder) {
            cancelPendingSave()
        } else if (st is State.Done || st is State.Failed) {
            _state.value = State.Idle
        }
    }

    private fun discardPendingInternal() {
        releaseOutputs(pendingOutputs)
        pendingOutputs = emptyList()
        pendingFormat = null
        pendingWorkTitle = ""
    }

    /**
     * 释放一次导出的全部临时产物：整目录删除会话目录（而不是只删文件留空目录），
     * 并取消临时目录的活跃登记。删除失败的目录由 ExportTempStore 的后续清扫兜底。
     */
    private fun releaseOutputs(outputs: List<ExportOutput>) {
        if (outputs.isEmpty()) return
        outputs
            .mapNotNull { it.file.parentFile }
            .distinctBy { it.absolutePath }
            .forEach { tempStore.discardDir(it) }
    }

    private suspend fun writeToTree(
        treeUri: Uri,
        files: List<ExportOutput>,
        format: ExportFormat,
    ): Int = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val parentId = DocumentsContract.getTreeDocumentId(treeUri)
            val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentId)
            var count = 0
            files.forEach { out ->
                val uri = DocumentsContract.createDocument(resolver, parent, format.mime, out.fileName)
                    ?: return@forEach
                resolver.openOutputStream(uri)?.use { target ->
                    out.file.inputStream().use { it.copyTo(target) }
                } ?: return@forEach
                count++
            }
            count
        }.getOrDefault(0)
    }

    private fun resultMessage(written: Int, files: List<ExportOutput>, failed: String): String = when {
        written == 0 -> failed
        files.size == 1 -> "已导出《${files.first().fileName}》，共 ${files.first().chapterCount} 话"
        else -> "已导出 $written 个文件（共 ${files.sumOf { it.chapterCount }} 话）"
    }
}
