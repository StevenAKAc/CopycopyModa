package com.purecopy.reader.feature.profile

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.purecopy.reader.core.backup.BackupManager
import com.purecopy.reader.core.ui.EinkModule
import com.purecopy.reader.core.ui.EinkModulePager
import com.purecopy.reader.core.ui.LocalAppSnackbar
import com.purecopy.reader.core.ui.LocalEinkMode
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

    fun setBackupEncrypt(enabled: Boolean) {
        viewModelScope.launch {
            prefs.updateBackupEncrypt(enabled)
            _uiState.update {
                it.copy(message = if (enabled) "已开启备份加密（AES-256-GCM）" else "已关闭备份加密")
            }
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
                    val updated = if (summary.sessionsUpdated > 0) "（更新 ${summary.sessionsUpdated} 条已有记录）" else ""
                    _uiState.update {
                        it.copy(
                            busy = false,
                            message = "已恢复 ${summary.bookshelfMerged} 条书架记录、${summary.foldersMerged} 个文件夹、" +
                                "${summary.historyMerged} 条历史和 ${summary.sessionsMerged} 条阅读时长记录$updated",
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
    val eink = LocalEinkMode.current

    var url by remember(settings.webDavUrl) { mutableStateOf(settings.webDavUrl) }
    var user by remember(settings.webDavUsername) { mutableStateOf(settings.webDavUsername) }
    var pass by remember(settings.webDavPassword) { mutableStateOf(settings.webDavPassword) }
    var dir by remember(settings.webDavRemoteDir) { mutableStateOf(settings.webDavRemoteDir) }
    // WebDAV 详细配置默认折叠：常用的是上传/拉取，配置只在需要时展开，墨水屏与普通版一致
    var configExpanded by remember { mutableStateOf(false) }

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
        val modules: List<EinkModule> = buildList {
            add(EinkModule("security") {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    // 独立的安全区块：明确同时作用于本地导出与 WebDAV 上传，不归属任一子区域
                    Text(
                        "备份安全（本地导出 + WebDAV 上传通用）",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("加密所有备份文件", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "同时作用于下方「导出 JSON」与「上传云端 / WebDAV」。" +
                                        "AES-256-GCM 加密后，本应用之外无法读取书名、历史与时长等真实信息；" +
                                        "跨设备导入或拉取时自动识别明文/密文并解密。",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Switch(
                                checked = settings.backupEncrypt,
                                onCheckedChange = viewModel::setBackupEncrypt,
                                enabled = !uiState.busy,
                            )
                        }
                    }
                }
            })
            add(EinkModule("local_backup") {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    HorizontalDivider()
                    Text("本地 JSON 备份", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        text = "包含书架、阅读进度、阅读历史、阅读时长记录与排版偏好（不含拷贝账号密码）。作品为唯一主键，书架状态/历史/时长记录依次挂在作品下；导入时按最新时间戳智能合并，重复导入不会把时长翻倍。",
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
                }
            })
            add(EinkModule("webdav_title") {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    HorizontalDivider()
                    Text("WebDAV 云同步（坚果云 / Alist / Nextcloud）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
            })
            // 常用操作在前：上传 / 拉取直接可用；配置默认折叠，避免占用大量纵向空间
            add(EinkModule("webdav_sync_actions") {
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
            })
            add(EinkModule("webdav_config_toggle") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { configExpanded = !configExpanded },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("WebDAV 配置", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = if (configExpanded) "点击收起服务器、账号与远端目录" else "展开编辑服务器、账号、应用密码与远端目录",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = if (configExpanded) "收起配置" else "展开配置",
                            modifier = Modifier.rotate(if (configExpanded) 90f else 0f),
                        )
                    }
                }
            })
            if (configExpanded) {
                add(EinkModule("webdav_url") {
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text("服务器地址") },
                        placeholder = { Text("https://dav.jianguoyun.com/dav/") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                })
                add(EinkModule("webdav_user") {
                    OutlinedTextField(
                        value = user,
                        onValueChange = { user = it },
                        label = { Text("账号") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                })
                add(EinkModule("webdav_pass") {
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it },
                        label = { Text("应用密码") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                })
                add(EinkModule("webdav_dir") {
                    OutlinedTextField(
                        value = dir,
                        onValueChange = { dir = it },
                        label = { Text("远端目录名") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                })
                add(EinkModule("webdav_config_actions") {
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
                })
            }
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
                Spacer(Modifier.height(10.dp))
            }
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
