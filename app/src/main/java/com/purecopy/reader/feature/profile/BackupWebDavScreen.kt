package com.purecopy.reader.feature.profile

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.purecopy.reader.core.backup.BackupManager
import com.purecopy.reader.core.ui.LocalAppSnackbar
import com.purecopy.reader.core.datastore.AppPreferencesRepository
import com.purecopy.reader.core.datastore.AppSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class BackupUiState(
    val busy: Boolean = false,
    val message: String? = null,
    /** 待确认的合并：原始 JSON 与预演报告（数据合并是高危操作，必须先给人看一眼） */
    val pendingImport: String? = null,
    val mergeReport: String? = null,
)

@HiltViewModel
class BackupViewModel @Inject constructor(
    private val backupManager: BackupManager,
    private val prefs: AppPreferencesRepository,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = prefs.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    private val _uiState = MutableStateFlow(BackupUiState())
    val uiState: StateFlow<BackupUiState> = _uiState.asStateFlow()

    fun saveWebDav(url: String, user: String, pass: String, dir: String) {
        viewModelScope.launch {
            prefs.updateWebDav(url, user, pass, dir)
            _uiState.update { it.copy(message = "WebDAV 配置已保存") }
        }
    }

    fun exportToAction(writeBlock: suspend (String) -> Unit) {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            runCatching {
                val json = backupManager.exportJson()
                writeBlock(json)
            }.onSuccess {
                _uiState.update { it.copy(busy = false, message = "本地 JSON 备份导出成功") }
            }.onFailure { err ->
                _uiState.update { it.copy(busy = false, message = "导出失败：${err.localizedMessage}") }
            }
        }
    }

    /** 先预演、再让人确认：只算不写，避免点一下就改了数据。 */
    fun previewImport(raw: String) {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            runCatching { backupManager.previewMerge(raw) }
                .onSuccess { report ->
                    _uiState.update {
                        it.copy(busy = false, pendingImport = raw, mergeReport = report.describe())
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(busy = false, message = "备份文件无法读取：${err.localizedMessage}") }
                }
        }
    }

    fun cancelImport() {
        _uiState.update { it.copy(pendingImport = null, mergeReport = null) }
    }

    fun confirmImport() {
        val raw = _uiState.value.pendingImport ?: return
        _uiState.update { it.copy(pendingImport = null, mergeReport = null) }
        importFromJson(raw)
    }

    fun importFromJson(raw: String) {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            runCatching { backupManager.importJson(raw) }
                .onSuccess { summary ->
                    _uiState.update {
                        it.copy(
                            busy = false,
                            message = "已恢复 ${summary.bookshelfMerged} 条书架记录、${summary.foldersMerged} 个文件夹和 ${summary.historyMerged} 条历史",
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(busy = false, message = "导入失败：${err.localizedMessage}") }
                }
        }
    }

    fun testWebDav(url: String, user: String, pass: String, dir: String) {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            prefs.updateWebDav(url, user, pass, dir)
            runCatching { backupManager.testWebDavConnection() }
                .onSuccess { code ->
                    _uiState.update { it.copy(busy = false, message = "WebDAV 连接成功 (HTTP $code)") }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(busy = false, message = err.localizedMessage ?: "连接失败") }
                }
        }
    }

    fun uploadWebDav(url: String, user: String, pass: String, dir: String) {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            prefs.updateWebDav(url, user, pass, dir)
            runCatching { backupManager.uploadToWebDav() }
                .onSuccess {
                    _uiState.update { it.copy(busy = false, message = "已上传备份到 WebDAV 云端") }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(busy = false, message = err.localizedMessage ?: "上传失败") }
                }
        }
    }

    fun restoreWebDav(url: String, user: String, pass: String, dir: String) {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            prefs.updateWebDav(url, user, pass, dir)
            // 云端拉取同样先预演，确认后才写库
            runCatching { backupManager.fetchWebDavJson() }
                .onSuccess { raw ->
                    _uiState.update { it.copy(busy = false) }
                    previewImport(raw)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(busy = false, message = err.localizedMessage ?: "拉取失败") }
                }
        }
    }

    fun consumeMessage() = _uiState.update { it.copy(message = null) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupWebDavScreen(
    onBack: () -> Unit,
    viewModel: BackupViewModel = hiltViewModel(),
) {
    val settings by viewModel.settings.collectAsState()
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    // 全局横幅（根 Scaffold 持有），切页面不中断倒计时
    val snackbar = LocalAppSnackbar.current

    var url by remember(settings.webDavUrl) { mutableStateOf(settings.webDavUrl) }
    var user by remember(settings.webDavUsername) { mutableStateOf(settings.webDavUsername) }
    var pass by remember(settings.webDavPassword) { mutableStateOf(settings.webDavPassword) }
    var dir by remember(settings.webDavRemoteDir) { mutableStateOf(settings.webDavRemoteDir) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.exportToAction { content ->
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(content.toByteArray(Charsets.UTF_8))
                    }
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (raw.isNotBlank()) viewModel.previewImport(raw)
            }
        }
    }

    LaunchedEffect(uiState.message) {
        uiState.message?.let {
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
                title = { Text("本地备份与 WebDAV 同步") },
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
            Text("本地 JSON 备份", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                text = "包含书架、阅读进度、阅读历史、阅读时长记录与排版偏好（不含拷贝账号密码）。导入时按最新时间戳智能合并，重复导入不会把时长翻倍。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { exportLauncher.launch(BackupManager.defaultJsonFileName()) },
                    enabled = !uiState.busy,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.FileUpload, contentDescription = null)
                    Text(" 导出 JSON")
                }
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) },
                    enabled = !uiState.busy,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.FileDownload, contentDescription = null)
                    Text(" 导入恢复")
                }
            }

            HorizontalDivider()
            Text("WebDAV 云同步（坚果云 / Alist / Nextcloud）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text("服务器地址") },
                placeholder = { Text("https://dav.jianguoyun.com/dav/") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = user,
                onValueChange = { user = it },
                label = { Text("账号") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = pass,
                onValueChange = { pass = it },
                label = { Text("应用密码") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = dir,
                onValueChange = { dir = it },
                label = { Text("远端目录名") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { viewModel.saveWebDav(url, user, pass, dir) },
                    enabled = !uiState.busy,
                    modifier = Modifier.weight(1f),
                ) { Text("保存配置") }
                OutlinedButton(
                    onClick = { viewModel.testWebDav(url, user, pass, dir) },
                    enabled = !uiState.busy,
                    modifier = Modifier.weight(1f),
                ) { Text("测试连接") }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { viewModel.uploadWebDav(url, user, pass, dir) },
                    enabled = !uiState.busy,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.CloudUpload, contentDescription = null)
                    Text(" 上传云端")
                }
                Button(
                    onClick = { viewModel.restoreWebDav(url, user, pass, dir) },
                    enabled = !uiState.busy,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.CloudDownload, contentDescription = null)
                    Text(" 拉取合并")
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    // 合并预演：把「会发生什么」先摆出来，确认后才真正写库
    uiState.pendingImport?.let { _ ->
        AlertDialog(
            onDismissRequest = viewModel::cancelImport,
            title = { Text("确认合并这份备份？") },
            text = {
                Column {
                    Text(
                        text = "合并不会覆盖本地数据：两边取并集，冲突按时间取新，阅读时长按会话去重、不会翻倍。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = uiState.mergeReport ?: "",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "导入前会自动留一份 pre-merge 快照，可在文件管理里回滚。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmImport) { Text("确认合并") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelImport) { Text("取消") }
            },
        )
    }
}
