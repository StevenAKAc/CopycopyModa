package com.purecopy.reader.feature.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.purecopy.reader.core.cache.DetailCache
import com.purecopy.reader.core.datastore.AppPreferencesRepository
import com.purecopy.reader.core.storage.TempCleanupSummary
import com.purecopy.reader.core.storage.TempStorageJanitor
import com.purecopy.reader.core.storage.TempStorageReport
import com.purecopy.reader.core.ui.EinkModule
import com.purecopy.reader.core.ui.EinkModulePager
import com.purecopy.reader.core.ui.LocalAppSnackbar
import com.purecopy.reader.core.ui.LocalEinkMode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.roundToInt

/**
 * 详情缓存池的设置页：改上限、看占用、一键清除。
 * 缓存只存在内存里，所以「清除」是立刻生效、不需要重启的。
 */
@HiltViewModel
class DetailCacheSettingsViewModel @Inject constructor(
    private val detailCache: DetailCache,
    private val prefs: AppPreferencesRepository,
    private val tempJanitor: TempStorageJanitor,
) : ViewModel() {

    val stats: StateFlow<DetailCache.CacheStats> = detailCache.stats

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _tempReport = MutableStateFlow(TempStorageReport())
    val tempReport: StateFlow<TempStorageReport> = _tempReport.asStateFlow()

    private var monitorJob: Job? = null

    init {
        refreshTempReport()
    }

    /** 重新扫描临时文件/回滚快照占用（不删除）。 */
    fun refreshTempReport() {
        viewModelScope.launch { reloadTempReport() }
    }

    private suspend fun reloadTempReport() {
        runCatching { tempJanitor.scan() }.onSuccess { _tempReport.value = it }
    }

    /** 页面可见期间每秒刷新，外部变化（自动清理、导出结束、其它操作）也能实时反映。 */
    fun startMonitoring() {
        if (monitorJob?.isActive == true) return
        monitorJob = viewModelScope.launch {
            while (isActive) {
                reloadTempReport()
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    fun stopMonitoring() {
        monitorJob?.cancel()
        monitorJob = null
    }

    /** 手动清理导出临时残留与写入 .tmp（保留回滚快照与活跃导出）。 */
    fun cleanupTempJunk() {
        viewModelScope.launch {
            val result = runCatching { tempJanitor.cleanupJunk() }.getOrDefault(TempCleanupSummary())
            reloadTempReport()
            _message.value = when {
                result.removedEntries > 0 && result.remaining.entries > 0 ->
                    "已清理临时文件，释放 ${formatCacheBytes(result.freedBytes)}；仍有 ${result.remaining.entries} 项未能删除，稍后自动重试"
                result.removedEntries > 0 ->
                    "已清理临时文件，释放 ${formatCacheBytes(result.freedBytes)}"
                result.remaining.entries > 0 ->
                    "仍有 ${result.remaining.entries} 项临时文件未能删除，稍后会自动重试"
                else -> "没有可清理的临时文件"
            }
        }
    }

    /** 手动清空导入前回滚快照（不可恢复）。 */
    fun clearPreMergeSnapshots() {
        viewModelScope.launch {
            val result = runCatching { tempJanitor.clearPreMergeSnapshots() }.getOrDefault(TempCleanupSummary())
            reloadTempReport()
            _message.value = when {
                result.removedEntries > 0 && result.remaining.entries > 0 ->
                    "已清空回滚快照，释放 ${formatCacheBytes(result.freedBytes)}；仍有 ${result.remaining.entries} 份未能删除"
                result.removedEntries > 0 ->
                    "已清空回滚快照，释放 ${formatCacheBytes(result.freedBytes)}"
                result.remaining.entries > 0 ->
                    "仍有 ${result.remaining.entries} 份回滚快照未能删除"
                else -> "没有可清空的回滚快照"
            }
        }
    }

    private companion object {
        const val POLL_INTERVAL_MS = 1_000L
    }

    /**
     * 滑块拖动：只落库，不弹提示。
     * 每挪一格弹一次会连成一串提示条挡住界面，而数值本身就显示在滑块旁边，不需要额外反馈。
     */
    fun setLimit(limit: Int) {
        viewModelScope.launch {
            prefs.updateDetailCacheLimit(limit.coerceIn(DetailCache.MIN_LIMIT, DetailCache.MAX_LIMIT))
        }
    }

    fun clear() {
        val count = stats.value.count
        detailCache.clear()
        _message.value = if (count > 0) "已清除 $count 部作品的详情缓存" else "缓存已经是空的"
    }

    fun consumeMessage() {
        _message.value = null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailCacheSettingsScreen(
    onBack: () -> Unit,
    viewModel: DetailCacheSettingsViewModel = hiltViewModel(),
) {
    val stats by viewModel.stats.collectAsState()
    val tempReport by viewModel.tempReport.collectAsState()
    val message by viewModel.message.collectAsState()
    val snackbar = LocalAppSnackbar.current
    var showClearConfirm by remember { mutableStateOf(false) }
    var showClearTempConfirm by remember { mutableStateOf(false) }
    var showClearPreMergeConfirm by remember { mutableStateOf(false) }
    val eink = LocalEinkMode.current

    DisposableEffect(Unit) {
        viewModel.startMonitoring()
        onDispose { viewModel.stopMonitoring() }
    }

    LaunchedEffect(message) {
        message?.let {
            snackbar.show(it)
            viewModel.consumeMessage()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                title = { Text("缓存与临时文件") },
            )
        },
    ) { innerPadding ->
        val modules: List<EinkModule> = buildList {
            add(EinkModule("cache_summary") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Rounded.Memory,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "已缓存 ${stats.count} / ${stats.limit} 部",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "已占用 ${formatCacheBytes(stats.approxBytes)} / ${formatCacheBytes(stats.diskLimitBytes)}（存于应用缓存目录）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (stats.titles.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                stats.titles.joinToString("、"),
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            })
            add(EinkModule("cache_limit") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "缓存上限",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "超限时按「最近打开时间 + 实际阅读时长」从低到高自动清理。" +
                            "单次阅读不足 30 秒算「找书」，只刷新时间、不占权重，需要腾地方时优先清掉。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Slider(
                        value = stats.limit.toFloat(),
                        onValueChange = { viewModel.setLimit(it.roundToInt()) },
                        valueRange = DetailCache.MIN_LIMIT.toFloat()..DetailCache.MAX_LIMIT.toFloat(),
                        steps = DetailCache.MAX_LIMIT - DetailCache.MIN_LIMIT - 1,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("${DetailCache.MIN_LIMIT} 部", style = MaterialTheme.typography.labelSmall)
                        Text("${DetailCache.MAX_LIMIT} 部", style = MaterialTheme.typography.labelSmall)
                    }
                }
            })
            add(EinkModule("cache_clear") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = { showClearConfirm = true },
                        enabled = stats.count > 0,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("一键清除缓存")
                    }
                    Text(
                        "缓存落盘保存，冷启动后可直接复用；清除只删这份缓存，不影响书架、阅读进度和已下载内容。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            })
            add(EinkModule("temp_header") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "临时文件清理",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "待清理临时文件：${formatCacheBytes(tempReport.junk.bytes)}（${tempReport.junk.files} 个文件）",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            })
            add(EinkModule("temp_export") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            "导出临时残留：${formatCacheBytes(tempReport.exportTemp.bytes)}" +
                                "（${tempReport.exportTemp.entries} 项）",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            "详情/备份写入临时文件：${formatCacheBytes(tempReport.detailWrites.bytes + tempReport.backupWrites.bytes)}" +
                                "（${tempReport.detailWrites.files + tempReport.backupWrites.files} 个）",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "包括进程中断遗留的导出成品/EPUB 暂存，以及缓存/备份写盘中断残留的 .tmp；" +
                                "正在导出或等待选择保存位置的目录受保护，不会误删。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { showClearTempConfirm = true },
                            enabled = tempReport.junk.entries > 0,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("清理临时文件")
                        }
                    }
                }
            })
            add(EinkModule("temp_premerge") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            "导入前回滚快照：${formatCacheBytes(tempReport.preMergeSnapshots.bytes)}" +
                                "（${tempReport.preMergeSnapshots.files} 份）",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "每次合并导入前自动保留的恢复点，最多 7 份；清空后将无法回滚之前的合并导入。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { showClearPreMergeConfirm = true },
                            enabled = tempReport.preMergeSnapshots.files > 0,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("清空回滚快照")
                        }
                    }
                }
            })
            add(EinkModule("temp_total") {
                Text(
                    "合计可手动清理：${formatCacheBytes(tempReport.totalBytes)}（${tempReport.totalFiles} 个文件）",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            })
        }
        if (eink) {
            EinkModulePager(
                modules = modules,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(16.dp),
                spacing = 14.dp,
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                modules.forEach { module ->
                    androidx.compose.runtime.key(module.key) { module.content() }
                }
            }
        }
    }

    if (showClearTempConfirm) {
        AlertDialog(
            onDismissRequest = { showClearTempConfirm = false },
            icon = { Icon(Icons.Rounded.DeleteSweep, contentDescription = null) },
            title = { Text("清理临时文件？") },
            text = {
                Text(
                    "将删除导出临时残留与写入中断的临时文件，预计释放 " +
                        "${formatCacheBytes(tempReport.junk.bytes)}（${tempReport.junk.files} 个文件）。" +
                        "不影响书架、阅读进度、离线下载与已保存的导出内容。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showClearTempConfirm = false
                    viewModel.cleanupTempJunk()
                }) {
                    Text("确认清理", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearTempConfirm = false }) { Text("取消") }
            },
        )
    }

    if (showClearPreMergeConfirm) {
        AlertDialog(
            onDismissRequest = { showClearPreMergeConfirm = false },
            icon = { Icon(Icons.Rounded.DeleteSweep, contentDescription = null) },
            title = { Text("清空导入前回滚快照？") },
            text = {
                Text(
                    "将删除 ${tempReport.preMergeSnapshots.files} 份导入前快照，释放 " +
                        "${formatCacheBytes(tempReport.preMergeSnapshots.bytes)}；清空后无法回滚之前的合并导入。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showClearPreMergeConfirm = false
                    viewModel.clearPreMergeSnapshots()
                }) {
                    Text("确认清空", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearPreMergeConfirm = false }) { Text("取消") }
            },
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            icon = { Icon(Icons.Rounded.DeleteSweep, contentDescription = null) },
            title = { Text("清除详情缓存？") },
            text = {
                Text(
                    "将释放 ${stats.count} 部作品的详情缓存（约 ${formatCacheBytes(stats.approxBytes)} 磁盘）。" +
                        "再次进入这些作品时会重新联网加载，书架与阅读进度不受影响。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showClearConfirm = false
                    viewModel.clear()
                }) {
                    Text("确认清除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("取消") }
            },
        )
    }
}

private fun formatCacheBytes(bytes: Long): String = when {
    bytes <= 0L -> "0 KB"
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "${bytes / 1024} KB"
    else -> String.format("%.1f MB", bytes / 1024.0 / 1024.0)
}
