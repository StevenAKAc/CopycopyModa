package com.purecopy.reader.feature.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.purecopy.reader.core.ui.components.PillFilterChip
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.purecopy.reader.core.database.DailyStatRow
import com.purecopy.reader.core.database.TopWorkRow
import com.purecopy.reader.core.database.TypeStatRow
import com.purecopy.reader.core.datastore.AppPreferencesRepository
import com.purecopy.reader.core.text.ChineseConverter
import com.purecopy.reader.core.time.TimeFormat
import com.purecopy.reader.core.ui.EinkModule
import com.purecopy.reader.core.ui.EinkModulePager
import com.purecopy.reader.core.ui.EinkPagerBar
import com.purecopy.reader.core.ui.LocalEinkMode
import com.purecopy.reader.core.ui.components.EmptyStateView
import com.purecopy.reader.data.repository.LibraryRepository
import com.purecopy.reader.domain.model.ContentType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

data class ReadingStatsUiState(
    val year: Int = TimeFormat.yearOf(System.currentTimeMillis()),
    val typeStats: List<TypeStatRow> = emptyList(),
    val daily: List<DailyStatRow> = emptyList(),
    val topWorks: List<TopWorkRow> = emptyList(),
) {
    val totalMillis: Long get() = typeStats.sumOf { it.totalMillis }
    val totalWorks: Int get() = typeStats.sumOf { it.works }
    val totalSessions: Int get() = typeStats.sumOf { it.sessions }
    val mangaMillis: Long get() = typeStats.firstOrNull { it.contentType == ContentType.MANGA.name }?.totalMillis ?: 0L
    val novelMillis: Long get() = typeStats.firstOrNull { it.contentType == ContentType.NOVEL.name }?.totalMillis ?: 0L
    val activeDays: Int get() = daily.count { it.totalMillis > 0L }
}

/**
 * 阅读统计：与「阅读历史」共用 `reading_sessions`，不做第二套计数。
 * 数据范围：按自然年分桶（跨年度不混算），总览 / 热力图 / Top 作品都走同一个年份窗口。
 */
@HiltViewModel
class ReadingStatsViewModel @Inject constructor(
    private val libraryRepository: LibraryRepository,
    private val prefs: AppPreferencesRepository,
) : ViewModel() {

    /** 统计表里的书名来自阅读会话表（入库时的旧文本），展示前按当前开关重新转换 */
    private val convertT2S: StateFlow<Boolean> = prefs.settings
        .map { it.convertTraditionalToSimplified }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    /**
     * 统计按「自然年」分桶：跨年度时不会把去年 12 月和今年 1 月混成一个总时长，
     * 也不会出现「热力图窗口与总时长口径不一致」这种两个数字打架的情况。
     */
    private val selectedYear = MutableStateFlow(TimeFormat.yearOf(System.currentTimeMillis()))

    val years: StateFlow<List<Int>> = libraryRepository.observeReadingYears()
        .map { list ->
            val current = TimeFormat.yearOf(System.currentTimeMillis())
            (list + current).distinct().sortedDescending()
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), listOf(TimeFormat.yearOf(System.currentTimeMillis())))

    val currentYear: StateFlow<Int> = selectedYear.asStateFlow()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<ReadingStatsUiState> = selectedYear
        .flatMapLatest { year ->
            val from = TimeFormat.yearStart(year)
            val to = TimeFormat.nextYearStart(year)
            combine(
                libraryRepository.observeTypeStats(from, to),
                libraryRepository.observeDailyStats(from, to),
                libraryRepository.observeTopWorks(from, to, limit = 8),
                convertT2S,
            ) { types, daily, top, t2s ->
                ReadingStatsUiState(
                    year = year,
                    typeStats = types,
                    daily = daily,
                    topWorks = if (t2s) {
                        top.map { it.copy(title = ChineseConverter.toSimplifiedTitle(it.title, true)) }
                    } else {
                        top
                    },
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReadingStatsUiState())

    fun selectYear(year: Int) {
        selectedYear.value = year
    }

    /**
     * 导出为 CSV（Excel 可直接打开）：
     * 只导「按作品汇总」的表，原始会话明细随 JSON 备份一起走，避免两个入口字段不一致。
     */
    fun exportCsv(context: android.content.Context, uri: android.net.Uri, onDone: (String) -> Unit) {
        viewModelScope.launch {
            runCatching {
                val year = uiState.value.year
                val rows = libraryRepository.getWorkTimeRows(
                    fromMillis = TimeFormat.yearStart(year),
                    toMillis = TimeFormat.nextYearStart(year),
                    limit = 2000,
                )
                val sb = StringBuilder()
                // BOM：Excel 打开中文不乱码
                sb.append('\uFEFF')
                sb.append("类型,书名,累计时长(分钟),阅读次数,首次阅读,上次阅读\r\n")
                val t2s = prefs.current().convertTraditionalToSimplified
                rows.forEach { row ->
                    val type = if (row.contentType == ContentType.MANGA.name) "漫画" else "轻小说"
                    sb.append(csvCell(type)).append(',')
                        .append(csvCell(ChineseConverter.toSimplifiedTitle(row.title, t2s))).append(',')
                        .append(row.totalMillis / 60_000L).append(',')
                        .append(row.sessions).append(',')
                        .append(csvCell(TimeFormat.dateFull(row.lastAt))).append(',')
                        .append(csvCell(TimeFormat.dateFull(row.lastAt))).append("\r\n")
                }
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(sb.toString().toByteArray(Charsets.UTF_8))
                } ?: error("无法写入目标文件")
                "已导出 ${rows.size} 条作品统计"
            }.onSuccess(onDone).onFailure { onDone("导出失败：${it.message}") }
        }
    }

    private fun csvCell(raw: String): String =
        if (raw.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + raw.replace("\"", "\"\"") + "\""
        } else raw
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadingStatsScreen(
    onBack: () -> Unit,
    viewModel: ReadingStatsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val years by viewModel.years.collectAsState()
    val currentYear by viewModel.currentYear.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val snackbar = com.purecopy.reader.core.ui.LocalAppSnackbar.current
    val eink = LocalEinkMode.current
    val exportLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        if (uri != null) viewModel.exportCsv(context, uri) { snackbar.show(it) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                title = { Text("阅读统计") },
                actions = {
                    androidx.compose.material3.IconButton(
                        onClick = {
                            val stamp = TimeFormat.dayKey(System.currentTimeMillis())
                            exportLauncher.launch("copycopymoda_阅读统计_$stamp.csv")
                        },
                    ) {
                        Icon(
                            Icons.Rounded.FileDownload,
                            contentDescription = "导出统计表（CSV）",
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        if (state.totalMillis <= 0L) {
            if (eink) {
                Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                    Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                        EmptyStateView(
                            title = "还没有阅读数据",
                            subtitle = "单次阅读超过 10 秒才会开始累计，读上几话再回来看看",
                        )
                    }
                    EinkPagerBar(page = 0, pageCount = 1, onPageChange = {})
                }
            } else {
                Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                    EmptyStateView(
                        title = "还没有阅读数据",
                        subtitle = "单次阅读超过 10 秒才会开始累计，读上几话再回来看看",
                    )
                }
            }
            return@Scaffold
        }

        val modules: List<EinkModule> = buildList {
            add(EinkModule("year") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    years.forEach { year ->
                        PillFilterChip(
                            selected = year == currentYear,
                            onClick = { viewModel.selectYear(year) },
                            label = "$year 年",
                        )
                    }
                }
            })
            add(EinkModule("summary") { SummaryCard(state) })
            add(EinkModule("split") { TypeSplitCard(state) })
            add(EinkModule("heatmap") { HeatmapCard(state) })
            // 标题与第一部作品绑成一个模块：不会出现标题孤零零留在上一页、作品全跑到下一页
            if (state.topWorks.isEmpty()) {
                add(EinkModule("top") {
                    Text("读得最久的作品", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                })
            } else {
                val first = state.topWorks.first()
                add(EinkModule("top_first") {
                    Column {
                        Text("读得最久的作品", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        TopWorkRowItem(first, showDivider = false)
                    }
                })
                state.topWorks.drop(1).forEach { work ->
                    add(EinkModule("top_${work.contentType}:${work.pathWord}") {
                        TopWorkRowItem(work, showDivider = true)
                    })
                }
            }
            add(EinkModule("footnote") {
                Text(
                    "统计口径：按自然年分桶（跨年不混算），单次阅读超过 10 秒才计入；数据与「阅读历史」同源，删除历史不会删除时长记录。",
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
                resetKey = currentYear,
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(modules, key = { it.key }) { module -> module.content() }
            }
        }
    }
}

@Composable
private fun SummaryCard(state: ReadingStatsUiState) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Insights, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("${state.year} 年", style = MaterialTheme.typography.labelMedium)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                // 不足 1 小时直接显示分钟，避免「0.0 小时」这种看着像没数据的文案
                if (state.totalMillis >= 3_600_000L) {
                    "${TimeFormat.hoursOneDecimal(state.totalMillis)} 小时"
                } else {
                    TimeFormat.duration(state.totalMillis)
                },
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Metric("累计作品", "${state.totalWorks} 部")
                Metric("阅读次数", "${state.totalSessions} 次")
                Metric("活跃天数", "${state.activeDays} 天")
                Metric(
                    "日均",
                    if (state.activeDays > 0) {
                        TimeFormat.durationCompact(state.totalMillis / state.activeDays)
                    } else "0m",
                )
            }
        }
    }
}

@Composable
private fun Metric(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TypeSplitCard(state: ReadingStatsUiState) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("分类占比", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            TypeBar("漫画", state.mangaMillis, state.totalMillis, MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(8.dp))
            TypeBar("轻小说", state.novelMillis, state.totalMillis, MaterialTheme.colorScheme.tertiary)
        }
    }
}

@Composable
private fun TypeBar(label: String, millis: Long, total: Long, color: Color) {
    val fraction = if (total > 0) (millis.toFloat() / total).coerceIn(0f, 1f) else 0f
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(
                "${TimeFormat.hoursOneDecimal(millis)} 小时 · ${(fraction * 100).toInt()}%",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp)),
            color = color,
        )
    }
}

/**
 * GitHub 风格热力图：26 列（周）× 7 行（周一→周日），
 * 颜色深浅按当日累计时长分 5 档，横轴自动滚到最近一周。
 */
@Composable
private fun HeatmapCard(state: ReadingStatsUiState) {
    val dailyMap = remember(state.daily) {
        state.daily.groupBy { it.day }.mapValues { entry -> entry.value.sumOf { it.totalMillis } }
    }
    val yearStart = TimeFormat.yearStart(state.year)
    val yearEnd = TimeFormat.nextYearStart(state.year)
    val todayStart = TimeFormat.startOfDay(System.currentTimeMillis())
    val weeks = remember(state.daily, state.year) {
        val firstDay = LocalDate.parse(TimeFormat.dayKey(yearStart))
        // 对齐到周一，保证每列正好 7 天
        val leading = (firstDay.dayOfWeek.value + 7 - 1) % 7
        val alignedStart = TimeFormat.plusDays(yearStart, -leading)
        buildList {
            var weekStart = alignedStart
            while (weekStart < yearEnd) {
                val days = (0..6).map { offset ->
                    val dayMillis = TimeFormat.plusDays(weekStart, offset)
                    // 年外/未来的格子给 -1，渲染成透明，避免把去年或明年的数据画进来
                    val inRange = dayMillis >= yearStart && dayMillis < yearEnd
                    val visible = inRange && dayMillis <= todayStart
                    dayMillis.toInt() to if (visible) dailyMap[TimeFormat.dayKey(dayMillis)].orZero() else -1L
                }
                add(days.map { (dayMillis, millis) -> dayMillis.toLong() to millis })
                weekStart = TimeFormat.plusDays(weekStart, 7)
            }
        }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(weeks.size) {
        if (weeks.isNotEmpty()) listState.scrollToItem(weeks.size - 1)
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("${state.year} 年热力图", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "按自然日累计；跨年度数据按年份分别统计，不会混算",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Row {
                // 左侧星期刻度
                Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.padding(end = 6.dp)) {
                    listOf("一", "", "三", "", "五", "", "日").forEach { label ->
                        Box(modifier = Modifier.size(width = 14.dp, height = 14.dp), contentAlignment = Alignment.Center) {
                            if (label.isNotBlank()) {
                                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                LazyRow(
                    state = listState,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    items(weeks.size) { index ->
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            weeks[index].forEach { (dayMillis, millis) ->
                                HeatCell(millis, dayMillis)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("少", style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.width(4.dp))
                listOf(0L, 20 * 60_000L, 60 * 60_000L, 120 * 60_000L, 180 * 60_000L).forEach { level ->
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 2.dp)
                            .size(12.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(heatColor(level)),
                    )
                }
                Spacer(Modifier.width(4.dp))
                Text("多", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun HeatCell(millis: Long, dayMillis: Long) {
    // -1 = 不属于当前年份或尚未到来：留空，不参与着色
    val hidden = millis < 0L
    Box(
        modifier = Modifier
            .size(14.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(
                if (hidden) Color.Transparent else heatColor(millis),
            ),
    )
}

@Composable
private fun heatColor(millis: Long): Color {
    val scheme = MaterialTheme.colorScheme
    return when {
        millis <= 0L -> scheme.surfaceContainerHighest
        millis <= 20 * 60_000L -> scheme.primary.copy(alpha = 0.22f)
        millis <= 60 * 60_000L -> scheme.primary.copy(alpha = 0.45f)
        millis <= 120 * 60_000L -> scheme.primary.copy(alpha = 0.70f)
        else -> scheme.primary
    }
}

@Composable
private fun TopWorkRowItem(work: TopWorkRow, showDivider: Boolean = false) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (showDivider) {
            // 作品之间用极细的横向网格线分隔，灰阶下也能引导视线对应作品与时长
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
        AsyncImage(
            model = work.cover,
            contentDescription = work.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(width = 40.dp, height = 56.dp)
                .clip(RoundedCornerShape(6.dp)),
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(work.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            Text(
                "${if (work.contentType == ContentType.MANGA.name) "漫画" else "轻小说"} · " +
                    "上次 ${TimeFormat.dateShort(work.lastAt)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
            Text(
                TimeFormat.durationCompact(work.totalMillis),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

private fun Long?.orZero(): Long = this ?: 0L
