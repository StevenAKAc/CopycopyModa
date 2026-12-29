package com.purecopy.reader.feature.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.purecopy.reader.core.ui.components.PillFilterChip
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.purecopy.reader.core.ui.EinkModule
import com.purecopy.reader.core.ui.EinkModulePager
import com.purecopy.reader.core.ui.LocalAppSnackbar
import com.purecopy.reader.core.ui.LocalEinkMode
import com.purecopy.reader.core.datastore.AppPreferencesRepository
import com.purecopy.reader.core.datastore.AppSettings
import com.purecopy.reader.core.datastore.ProxyMode
import com.purecopy.reader.core.network.CopyMangaDefaults
import com.purecopy.reader.core.network.NetworkClientManager
import com.purecopy.reader.core.network.NodeSpeedTester
import com.purecopy.reader.core.network.NodeTestResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class NetworkToolboxUiState(
    val isTesting: Boolean = false,
    val testResults: List<NodeTestResult> = emptyList(),
    val message: String? = null,
)

@HiltViewModel
class NetworkToolboxViewModel @Inject constructor(
    private val prefs: AppPreferencesRepository,
    private val speedTester: NodeSpeedTester,
    private val clientManager: NetworkClientManager,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = prefs.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    private val _uiState = MutableStateFlow(NetworkToolboxUiState())
    val uiState: StateFlow<NetworkToolboxUiState> = _uiState.asStateFlow()

    fun save(
        apiHost: String,
        webHost: String,
        cdnRegion: Int,
        appVersion: String,
        proxyMode: ProxyMode,
        proxyHost: String,
        proxyPort: Int,
        enableWebViewFallback: Boolean,
        optionalAuthKey: String,
        allowInsecureTls: Boolean,
        enableSmartDoh: Boolean,
    ) {
        viewModelScope.launch {
            prefs.updateNetwork(
                apiHost = apiHost,
                webHost = webHost,
                cdnRegion = cdnRegion,
                appVersion = appVersion,
                proxyMode = proxyMode,
                proxyHost = proxyHost,
                proxyPort = proxyPort,
                enableWebViewFallback = enableWebViewFallback,
                optionalAuthKey = optionalAuthKey,
                allowInsecureTls = allowInsecureTls,
                enableSmartDoh = enableSmartDoh,
            )
            clientManager.applySettingsImmediately(prefs.current())
            _uiState.update { it.copy(message = "网络配置已保存并立即生效") }
        }
    }

    fun runSpeedTest(extraHost: String) {
        if (_uiState.value.isTesting) return
        viewModelScope.launch {
            _uiState.update { it.copy(isTesting = true) }
            val candidates = (listOf(extraHost) + CopyMangaDefaults.PRESET_API_HOSTS + CopyMangaDefaults.HOT_MANGA_HOSTS.take(3))
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
            val results = speedTester.testHosts(candidates)
            val best = results.firstOrNull { it.reachable }
            _uiState.update {
                it.copy(
                    isTesting = false,
                    testResults = results,
                    message = if (best != null) "最快可用节点：${best.host} (${best.latencyMs}ms)" else "所有节点均未连通，请检查代理或自定义域名",
                )
            }
        }
    }

    fun consumeMessage() = _uiState.update { it.copy(message = null) }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NetworkToolboxScreen(
    onBack: () -> Unit,
    viewModel: NetworkToolboxViewModel = hiltViewModel(),
) {
    val settings by viewModel.settings.collectAsState()
    val uiState by viewModel.uiState.collectAsState()
    // 全局横幅（根 Scaffold 持有），切页面不中断倒计时
    val snackbar = LocalAppSnackbar.current
    val eink = LocalEinkMode.current

    var apiHost by remember(settings.apiHost) { mutableStateOf(settings.apiHost) }
    var webHost by remember(settings.webHost) { mutableStateOf(settings.webHost) }
    var cdnRegion by remember(settings.cdnRegion) { mutableIntStateOf(settings.cdnRegion) }
    var appVersion by remember(settings.appVersion) { mutableStateOf(settings.appVersion) }
    var proxyMode by remember(settings.proxyMode) { mutableStateOf(settings.proxyMode) }
    var proxyHost by remember(settings.proxyHost) { mutableStateOf(settings.proxyHost) }
    var proxyPortText by remember(settings.proxyPort) { mutableStateOf(settings.proxyPort.toString()) }
    var webViewFallback by remember(settings.enableWebViewFallback) { mutableStateOf(settings.enableWebViewFallback) }
    var allowInsecureTls by remember(settings.allowInsecureTls) { mutableStateOf(settings.allowInsecureTls) }
    var enableSmartDoh by remember(settings.enableSmartDoh) { mutableStateOf(settings.enableSmartDoh) }
    var optionalAuthKey by remember(settings.optionalAuthKey) { mutableStateOf(settings.optionalAuthKey) }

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
                title = { Text("网络工具箱") },
            )
        },
    ) { innerPadding ->
        val modules: List<EinkModule> = buildList {
            add(EinkModule("api_module") {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("API 与网页域名", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = apiHost,
                        onValueChange = { apiHost = it },
                        label = { Text("API 域名（不含 https://）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CopyMangaDefaults.PRESET_API_HOSTS.forEach { preset ->
                            PillFilterChip(
                                selected = apiHost.trim() == preset,
                                onClick = { apiHost = preset },
                                label = preset,
                            )
                        }
                    }
                }
            })
            add(EinkModule("web_module") {
                OutlinedTextField(
                    value = webHost,
                    onValueChange = { webHost = it },
                    label = { Text("网页端 / 登录域名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            })
            add(EinkModule("cdn_region") {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    HorizontalDivider()
                    Text("CDN 线路与协议头", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillFilterChip(
                            selected = cdnRegion == 1,
                            onClick = { cdnRegion = 1 },
                            label = "大陆线路 (region=1)",
                        )
                        PillFilterChip(
                            selected = cdnRegion == 0,
                            onClick = { cdnRegion = 0 },
                            label = "海外线路 (region=0)",
                        )
                    }
                }
            })
            add(EinkModule("app_version") {
                OutlinedTextField(
                    value = appVersion,
                    onValueChange = { appVersion = it },
                    label = { Text("模拟官方 App 版本号") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            })
            add(EinkModule("auth_key") {
                OutlinedTextField(
                    value = optionalAuthKey,
                    onValueChange = { optionalAuthKey = it },
                    label = { Text("可选 API 签名密钥 (X-Auth-Signature)") },
                    placeholder = { Text("留空则走标准 Header") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            })
            add(EinkModule("webview_fallback") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("启用无广告 WebView 兜底解析")
                        Text(
                            "当轻小说或漫画接口被限流/锁章时尝试网页提取",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = webViewFallback, onCheckedChange = { webViewFallback = it })
                }
            })
            add(EinkModule("smart_doh") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("智能防污染 DNS（IPv4 优先 + DoH）")
                        Text(
                            "直连时通过 DNSPod/阿里 DoH 解析并优先 IPv4，减少 5G 长时间转圈",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = enableSmartDoh, onCheckedChange = { enableSmartDoh = it })
                }
            })
            add(EinkModule("insecure_tls") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("允许代理 / 自签 HTTPS 证书")
                        Text(
                            "仅在开代理仍报 CertPathValidatorException 时开启",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = allowInsecureTls, onCheckedChange = { allowInsecureTls = it })
                }
            })
            add(EinkModule("proxy_mode") {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    HorizontalDivider()
                    Text("内置代理配置", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProxyMode.entries.forEach { mode ->
                            PillFilterChip(
                                selected = proxyMode == mode,
                                onClick = { proxyMode = mode },
                                label = mode.label,
                            )
                        }
                    }
                }
            })
            if (proxyMode != ProxyMode.NONE) {
                add(EinkModule("proxy_fields") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = proxyHost,
                            onValueChange = { proxyHost = it },
                            label = { Text("代理主机") },
                            singleLine = true,
                            modifier = Modifier.weight(1.4f),
                        )
                        OutlinedTextField(
                            value = proxyPortText,
                            onValueChange = { proxyPortText = it.filter(Char::isDigit) },
                            label = { Text("端口") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(0.8f),
                        )
                    }
                })
            }
            add(EinkModule("actions") {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            viewModel.save(
                                apiHost = apiHost,
                                webHost = webHost,
                                cdnRegion = cdnRegion,
                                appVersion = appVersion,
                                proxyMode = proxyMode,
                                proxyHost = proxyHost,
                                proxyPort = proxyPortText.toIntOrNull() ?: 7890,
                                enableWebViewFallback = webViewFallback,
                                optionalAuthKey = optionalAuthKey,
                                allowInsecureTls = allowInsecureTls,
                                enableSmartDoh = enableSmartDoh,
                            )
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("保存并生效")
                    }
                    OutlinedButton(
                        onClick = { viewModel.runSpeedTest(apiHost) },
                        enabled = !uiState.isTesting,
                        modifier = Modifier.weight(1f),
                    ) {
                        if (uiState.isTesting) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("一键节点测速")
                    }
                }
            })
            // 测速结果每条独立成模块：测速完成后条目数增加，分页会自动重算并追加页面
            if (uiState.testResults.isNotEmpty()) {
                add(EinkModule("results_title") {
                    Text("节点测速结果", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                })
                uiState.testResults.forEachIndexed { index, res ->
                    add(EinkModule("result_${index}_${res.host}") {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(res.host, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        text = if (res.reachable) "可用 · HTTP ${res.statusCode} · ${res.latencyMs}ms" else "不可达 · ${res.error}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (res.reachable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                    )
                                }
                                if (res.reachable) {
                                    TextButton(onClick = { apiHost = res.host }) {
                                        Text("使用")
                                    }
                                }
                            }
                        }
                    })
                }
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
}
