package com.purecopy.reader.feature.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import com.purecopy.reader.core.ui.LocalAppSnackbar
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
) : ViewModel() {

    val stats: StateFlow<DetailCache.CacheStats> = detailCache.stats

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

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
    val message by viewModel.message.collectAsState()
    val snackbar = LocalAppSnackbar.current
    var showClearConfirm by remember { mutableStateOf(false) }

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
                title = { Text("详情缓存") },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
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
