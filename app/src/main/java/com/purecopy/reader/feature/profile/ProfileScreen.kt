package com.purecopy.reader.feature.profile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.purecopy.reader.BuildConfig
import com.purecopy.reader.core.cache.DetailCache
import com.purecopy.reader.core.database.ReadingHistoryEntity
import com.purecopy.reader.core.ui.EinkModule
import com.purecopy.reader.core.ui.EinkModulePager
import com.purecopy.reader.core.ui.LocalAppSnackbar
import com.purecopy.reader.core.ui.LocalEinkMode
import com.purecopy.reader.core.datastore.AppPreferencesRepository
import com.purecopy.reader.core.datastore.AppSettings
import com.purecopy.reader.core.datastore.ThemeMode
import com.purecopy.reader.data.repository.LibraryRepository
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.domain.source.ContentSource
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.purecopy.reader.R
import com.purecopy.reader.core.AppEvents

data class ProfileUiState(
    val isLoggingIn: Boolean = false,
    val message: String? = null,
)

@HiltViewModel
class ProfileViewModel @Inject constructor(
    private val prefs: AppPreferencesRepository,
    private val source: ContentSource,
    private val libraryRepository: LibraryRepository,
    private val detailCache: DetailCache,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = prefs.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    val history: StateFlow<List<ReadingHistoryEntity>> = libraryRepository.observeHistory(null)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val cacheStats: StateFlow<DetailCache.CacheStats> = detailCache.stats

    private val _uiState = MutableStateFlow(ProfileUiState())
    val uiState: StateFlow<ProfileUiState> = _uiState.asStateFlow()

    fun loginWithPassword(username: String, password: String) {
        if (username.isBlank() || password.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoggingIn = true) }
            runCatching { source.login(username, password, preferWebChannel = true) }
                .onSuccess { profile ->
                    prefs.saveAccount(profile.token, profile.username, profile.nickname, profile.avatar)
                    _uiState.update { it.copy(isLoggingIn = false, message = "登录成功：${profile.nickname.ifBlank { profile.username }}") }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoggingIn = false, message = "登录失败：${err.localizedMessage}") }
                }
        }
    }

    fun loginWithToken(token: String) {
        if (token.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoggingIn = true) }
            runCatching { source.verifyToken(token) }
                .onSuccess { profile ->
                    prefs.saveAccount(profile.token, profile.username, profile.nickname, profile.avatar)
                    _uiState.update { it.copy(isLoggingIn = false, message = "Token 校验通过") }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoggingIn = false, message = "Token 无效：${err.localizedMessage}") }
                }
        }
    }

    fun syncCollections() {
        viewModelScope.launch {
            runCatching { libraryRepository.syncRemoteCollections() }
                .onSuccess { count ->
                    _uiState.update { it.copy(message = "已从拷贝账号同步导入 $count 部收藏") }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(message = err.localizedMessage ?: "同步失败") }
                }
        }
    }

    fun logout() {
        viewModelScope.launch {
            prefs.clearAccount()
            _uiState.update { it.copy(message = "已退出拷贝账号（本地书架完整保留）") }
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            libraryRepository.clearHistory()
            _uiState.update { it.copy(message = "阅读历史已清空") }
        }
    }

    fun setTheme(mode: ThemeMode, dynamicColor: Boolean) {
        viewModelScope.launch { prefs.updateTheme(mode, dynamicColor) }
    }

    fun setLargeScreenMode(enabled: Boolean) {
        viewModelScope.launch { prefs.updateLargeScreenMode(enabled) }
    }

    fun setEinkMode(enabled: Boolean) {
        viewModelScope.launch { prefs.updateEinkMode(enabled) }
    }

    fun setDownloadParallelism(value: Int) {
        viewModelScope.launch { prefs.updateDownloadParallelism(value) }
    }

    fun setT2S(global: Boolean, novel: Boolean) {
        viewModelScope.launch {
            val globalChanged = prefs.current().convertTraditionalToSimplified != global
            prefs.updateT2S(global, novel)
            // 详情缓存里存的是按旧开关转换过的标题/简介，切全局开关时丢弃，避免再进详情看到旧字形
            if (globalChanged) detailCache.clear()
            // 通知各列表重新取数，否则已加载的内容不会跟着变
            AppEvents.bumpT2s()
        }
    }

    fun consumeMessage() = _uiState.update { it.copy(message = null) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    onOpenDownloads: () -> Unit,
    onOpenNetworkToolbox: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenCacheSettings: () -> Unit,
    onOpenDetail: (ContentType, String) -> Unit,
    viewModel: ProfileViewModel = hiltViewModel(),
) {
    val settings by viewModel.settings.collectAsState()
    val history by viewModel.history.collectAsState()
    val uiState by viewModel.uiState.collectAsState()
    // 全局横幅（根 Scaffold 持有），切页面不中断倒计时
    val snackbar = LocalAppSnackbar.current
    val cacheStats by viewModel.cacheStats.collectAsState()
    var showLoginDialog by remember { mutableStateOf(false) }
    var versionTapped by remember { mutableStateOf(false) }
    val eink = LocalEinkMode.current
    val einkListColors = if (eink) {
        ListItemDefaults.colors(
            containerColor = Color.White,
            headlineColor = Color.Black,
            supportingColor = Color.Black,
            leadingIconColor = Color.Black,
            trailingIconColor = Color.Black,
        )
    } else {
        ListItemDefaults.colors()
    }

    LaunchedEffect(uiState.message) {
        uiState.message?.let {
            snackbar.show(it)
            viewModel.consumeMessage()
        }
    }

    LaunchedEffect(versionTapped) {
        if (versionTapped) {
            snackbar.show("当前已是最新版本（自动检查更新将在后续版本开放）")
            versionTapped = false
        }
    }

    Scaffold(
        containerColor = if (eink) Color.White else MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("我的 · ${stringResource(R.string.app_name)}") },
                colors = if (eink) {
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.White,
                        titleContentColor = Color.Black,
                        navigationIconContentColor = Color.Black,
                        actionIconContentColor = Color.Black,
                    )
                } else {
                    TopAppBarDefaults.topAppBarColors()
                },
            )
        },
    ) { innerPadding ->
        val modules: List<EinkModule> = buildList {
            add(EinkModule("account") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    colors = if (eink) {
                        CardDefaults.cardColors(containerColor = Color.White, contentColor = Color.Black)
                    } else {
                        CardDefaults.cardColors()
                    },
                    elevation = if (eink) CardDefaults.cardElevation(defaultElevation = 0.dp) else CardDefaults.cardElevation(),
                    border = if (eink) BorderStroke(1.5.dp, Color.Black) else null,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AccountCircle,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (settings.isLoggedIn) {
                                    settings.copyNickname.ifBlank { settings.copyUsername.ifBlank { "已登录拷贝账号" } }
                                } else {
                                    "游客模式（本地书架）"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = if (settings.isLoggedIn) "可一键导入云端漫画/轻小说收藏" else "可选登录拷贝账号同步收藏夹",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (eink) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (settings.isLoggedIn) {
                            IconButton(onClick = viewModel::syncCollections) {
                                Icon(Icons.Rounded.Sync, contentDescription = "同步收藏")
                            }
                            IconButton(onClick = viewModel::logout) {
                                Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = "退出")
                            }
                        } else {
                            Button(onClick = { showLoginDialog = true }, enabled = !uiState.isLoggingIn) {
                                Text("登录")
                            }
                        }
                    }
                }
            })

            // Core tools：按单个 ListItem / 设置块拆成模块，便于墨水屏自动分页不切割
            add(EinkModule("tool_download") {
                ListItem(
                    headlineContent = { Text("离线下载与缓存管理") },
                    supportingContent = { Text("管理已缓存的漫画章节与轻小说分卷") },
                    leadingContent = { Icon(Icons.Rounded.Download, contentDescription = null) },
                    colors = einkListColors,
                    modifier = Modifier.clickable(onClick = onOpenDownloads),
                )
            })
            add(EinkModule("download_parallel") {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Text("下载并发数", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "同时下载的章节数（默认 8）。阅读、详情、首页/分类/排行或应用退到后台时" +
                            "自动压到 2 路；其余页面（含下载管理）按设定数量全速下载。",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (eink) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(2, 4, 6, 8, 12, 16).forEach { value ->
                            ProfileChip(
                                selected = settings.downloadParallelism == value,
                                onClick = { viewModel.setDownloadParallelism(value) },
                                label = "$value",
                                eink = eink,
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            })
            add(EinkModule("tool_network") {
                ListItem(
                    headlineContent = { Text("网络工具箱") },
                    supportingContent = { Text("当前节点：${settings.apiHost} · ${settings.proxyMode.label}") },
                    leadingContent = { Icon(Icons.Rounded.Hub, contentDescription = null) },
                    colors = einkListColors,
                    modifier = Modifier.clickable(onClick = onOpenNetworkToolbox),
                )
            })
            add(EinkModule("tool_backup") {
                ListItem(
                    headlineContent = { Text("本地备份与 WebDAV 同步") },
                    supportingContent = { Text("JSON 导入导出 · 坚果云/Alist/Nextcloud 云端合并") },
                    leadingContent = { Icon(Icons.Rounded.Backup, contentDescription = null) },
                    colors = einkListColors,
                    modifier = Modifier.clickable(onClick = onOpenBackup),
                )
            })
            add(EinkModule("tool_history") {
                ListItem(
                    headlineContent = { Text("阅读历史") },
                    supportingContent = { Text("共 ${history.size} 条 · 清空等操作在二级页完成") },
                    leadingContent = { Icon(Icons.Rounded.History, contentDescription = null) },
                    colors = einkListColors,
                    modifier = Modifier.clickable(onClick = onOpenHistory),
                )
            })
            add(EinkModule("tool_stats") {
                ListItem(
                    headlineContent = { Text("阅读统计") },
                    supportingContent = { Text("漫画/小说分开计时 · 累计时长 · 阅读热力图") },
                    leadingContent = { Icon(Icons.Rounded.Insights, contentDescription = null) },
                    colors = einkListColors,
                    modifier = Modifier.clickable(onClick = onOpenStats),
                )
            })
            add(EinkModule("tool_cache") {
                ListItem(
                    headlineContent = { Text("缓存与临时文件") },
                    supportingContent = {
                        Text("已缓存 ${cacheStats.count} / ${cacheStats.limit} 部 · 临时文件清理（显示具体占用）")
                    },
                    leadingContent = { Icon(Icons.Rounded.Memory, contentDescription = null) },
                    colors = einkListColors,
                    modifier = Modifier.clickable(onClick = onOpenCacheSettings),
                )
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = if (eink) Color.Black else MaterialTheme.colorScheme.outlineVariant,
                )
            })

            // Appearance & preferences
            add(EinkModule("prefs_look") {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Text("外观与阅读偏好", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    // 墨水屏固定白底黑字灰阶：配色模式 / 动态取色在墨水屏下没有意义，直接不显示
                    if (!eink) {
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                ThemeMode.SYSTEM to "跟随系统",
                                ThemeMode.LIGHT to "浅色",
                                ThemeMode.DARK to "深色",
                            ).forEach { (mode, label) ->
                                ProfileChip(
                                    selected = settings.themeMode == mode,
                                    onClick = { viewModel.setTheme(mode, settings.dynamicColor) },
                                    label = label,
                                    eink = eink,
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Material You 动态取色 (Android 12+)")
                            ProfileSwitch(
                                checked = settings.dynamicColor,
                                onCheckedChange = { viewModel.setTheme(settings.themeMode, it) },
                                eink = eink,
                            )
                        }
                    } else {
                        Spacer(Modifier.height(6.dp))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("大屏模式")
                            Text(
                                "平板布局，并锁定当前方向（禁用自动旋转）",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (eink) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        ProfileSwitch(
                            checked = settings.largeScreenMode,
                            onCheckedChange = viewModel::setLargeScreenMode,
                            eink = eink,
                        )
                    }
                }
            })
            add(EinkModule("prefs_eink") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("墨水屏模式")
                        Text(
                            "去动画与横幅、黑白高对比、一级界面按钮整页翻页（墨水屏专用包默认开启）",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (eink) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    ProfileSwitch(
                        checked = settings.einkMode,
                        onCheckedChange = viewModel::setEinkMode,
                        eink = eink,
                    )
                }
            })
            add(EinkModule("prefs_t2s") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("全局繁转简（书名 / 简介 / 目录）")
                    ProfileSwitch(
                        checked = settings.convertTraditionalToSimplified,
                        onCheckedChange = { viewModel.setT2S(it, settings.novelConvertT2S) },
                        eink = eink,
                    )
                }
            })
            add(EinkModule("prefs_novel") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("轻小说正文自动繁转简")
                    ProfileSwitch(
                        checked = settings.novelConvertT2S,
                        onCheckedChange = { viewModel.setT2S(settings.convertTraditionalToSimplified, it) },
                        eink = eink,
                    )
                }
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = if (eink) Color.Black else MaterialTheme.colorScheme.outlineVariant,
                )
            })

            // 版本号：只做展示与点击反馈，检查更新留给后续版本
            add(EinkModule("version") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { versionTapped = true }
                        .padding(vertical = if (eink) 6.dp else 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "CopycopyModa v${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = if (eink) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "点击检查更新",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (eink) Color.Black else MaterialTheme.colorScheme.primary,
                    )
                }
            })
        }
        if (eink) {
            EinkModulePager(
                modules = modules,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(0.dp),
                spacing = 4.dp,
                // 模块自身已带内边距；末页若只剩版本号小字，可把间距压到 0 并回前一页
                minSpacing = 0.dp,
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                items(modules, key = { it.key }) { module -> module.content() }
            }
        }
    }

    if (showLoginDialog) {
        CopyLoginDialog(
            onDismiss = { showLoginDialog = false },
            onPasswordLogin = { u, p ->
                showLoginDialog = false
                viewModel.loginWithPassword(u, p)
            },
            onTokenLogin = { t ->
                showLoginDialog = false
                viewModel.loginWithToken(t)
            },
        )
    }
}

@Composable
private fun CopyLoginDialog(
    onDismiss: () -> Unit,
    onPasswordLogin: (String, String) -> Unit,
    onTokenLogin: (String) -> Unit,
) {
    var useToken by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    val eink = LocalEinkMode.current

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("登录拷贝漫画账号") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProfileChip(
                        selected = !useToken,
                        onClick = { useToken = false },
                        label = "账号密码",
                        eink = eink,
                    )
                    ProfileChip(
                        selected = useToken,
                        onClick = { useToken = true },
                        label = "Token 导入",
                        eink = eink,
                    )
                }
                if (!useToken) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("用户名") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("密码") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                    )
                } else {
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        label = { Text("粘贴拷贝 Token") },
                        maxLines = 3,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (useToken) onTokenLogin(token) else onPasswordLogin(username, password)
                },
            ) { Text("确认登录") }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun ProfileChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    eink: Boolean,
) {
    if (eink) {
        // 墨水屏：选中的黑底白字加粗，未选中纯白底 + 纯黑描边，灰阶下对比最清楚
        FilterChip(
            selected = selected,
            onClick = onClick,
            label = {
                Text(
                    label,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                )
            },
            colors = FilterChipDefaults.filterChipColors(
                containerColor = Color.White,
                labelColor = Color.Black,
                selectedContainerColor = Color.Black,
                selectedLabelColor = Color.White,
            ),
            border = BorderStroke(if (selected) 2.dp else 1.dp, Color.Black),
        )
    } else {
        FilterChip(
            selected = selected,
            onClick = onClick,
            label = { Text(label) },
        )
    }
}

@Composable
private fun ProfileSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    eink: Boolean,
    enabled: Boolean = true,
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        colors = if (eink) {
            // 墨水屏：开 = 纯黑轨道 + 白滑块，关 = 纯白轨道 + 黑滑块 + 纯黑描边
            SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Color.Black,
                checkedBorderColor = Color.Black,
                checkedIconColor = Color.Black,
                uncheckedThumbColor = Color.Black,
                uncheckedTrackColor = Color.White,
                uncheckedBorderColor = Color.Black,
                uncheckedIconColor = Color.White,
            )
        } else {
            SwitchDefaults.colors()
        },
    )
}
