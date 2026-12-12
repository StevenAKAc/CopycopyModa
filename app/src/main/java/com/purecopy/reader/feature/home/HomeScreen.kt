package com.purecopy.reader.feature.home

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.purecopy.reader.core.datastore.AppPreferencesRepository
import com.purecopy.reader.core.ui.components.ContentTypeSegmentedBar
import com.purecopy.reader.core.ui.components.EmptyStateView
import com.purecopy.reader.core.ui.components.ErrorRetryView
import com.purecopy.reader.core.ui.components.LoadingBox
import com.purecopy.reader.core.ui.components.WorkGridCard
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.domain.model.HomeFeed
import com.purecopy.reader.domain.model.WorkSummary
import com.purecopy.reader.domain.source.ContentSource
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.purecopy.reader.core.AppEvents
import kotlinx.coroutines.flow.drop
import androidx.compose.ui.platform.LocalConfiguration

data class HomeUiState(
    val contentType: ContentType = ContentType.MANGA,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val feed: HomeFeed = HomeFeed(),
    val collapsedSectionKeys: Set<String> = emptySet(),
    val error: String? = null,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val source: ContentSource,
    prefs: AppPreferencesRepository,
) : ViewModel() {

    /** 大屏模式开关：手机上打开它并横屏，也要走大屏横幅布局 */
    val largeScreenMode: StateFlow<Boolean> = prefs.settings
        .map { it.largeScreenMode }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()
    private val cache = mutableMapOf<ContentType, HomeFeed>()

    init {

        viewModelScope.launch {

            AppEvents.t2sVersion.drop(1).collect {
                // 缓存里的标题是按旧开关转换过的，必须整批丢掉，
                // 否则切回漫画/小说 tab 又会出现繁体标题（这就是「一级界面不生效」的来源）
                cache.clear()
                refresh()
            }

        }

    }


    init {
        load(ContentType.MANGA, forceRefresh = false)
    }

    fun selectType(type: ContentType) {
        if (_uiState.value.contentType == type && _uiState.value.feed.sections.isNotEmpty()) return
        _uiState.update { it.copy(contentType = type) }
        load(type, forceRefresh = false)
    }

    fun toggleSectionCollapsed(sectionId: String) {
        _uiState.update { cur ->
            val next = if (sectionId in cur.collapsedSectionKeys) {
                cur.collapsedSectionKeys - sectionId
            } else {
                cur.collapsedSectionKeys + sectionId
            }
            cur.copy(collapsedSectionKeys = next)
        }
    }

    fun refresh() {
        load(_uiState.value.contentType, forceRefresh = true)
    }

    /** 已经尝试过补量的板块（按 contentType:key 记），避免重复请求与死循环 */
    private val filledSections = mutableSetOf<String>()

    /**
     * 大屏横屏专用：某块板块被顶部栅格去重后不够铺满一行时，向服务器再要一页，
     * 直到「去掉顶部已展示的书」之后仍有 [required] 部，保证下方每行不出现空缺。
     */
    fun fillShortSections(required: Int, excluded: Set<String>) {
        val currentType = _uiState.value.contentType
        val sections = _uiState.value.feed.sections
        if (sections.isEmpty() || required <= 0) return
        viewModelScope.launch {
            var changed = false
            val updated = sections.map { section ->
                if (section.key.isBlank()) return@map section
                val unique = section.items.count { "${it.contentType}:${it.pathWord}" !in excluded }
                if (unique >= required) return@map section
                if (!filledSections.add("${currentType.name}:${section.key}")) return@map section
                val more: List<WorkSummary> = runCatching {
                    source.getHomeSectionMore(section.key, offset = section.items.size, limit = 21).items
                }.getOrDefault(emptyList())
                if (more.isEmpty()) return@map section
                changed = true
                section.copy(
                    items = (section.items + more).distinctBy { "${it.contentType}:${it.pathWord}" },
                )
            }
            if (changed) {
                _uiState.update { it.copy(feed = it.feed.copy(sections = updated)) }
            }
        }
    }

    private fun load(type: ContentType, forceRefresh: Boolean) {
        val cached = cache[type]
        if (!forceRefresh && cached != null) {
            // 换了一份列表就要允许重新补量，否则切回来会是「补齐前的短行」
            filledSections.clear()
            _uiState.update { it.copy(isLoading = false, isRefreshing = false, feed = cached, error = null) }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = cached == null,
                    isRefreshing = cached != null,
                    error = null,
                )
            }
            runCatching { source.getHome(type) }
                .onSuccess { feed ->
                    cache[type] = feed
                    // 刷新/切换类型会拿到一份全新列表，之前「已补过」的标记必须失效，
                    // 否则补量逻辑会被短路，刷新后又变回缺几本的短行
                    filledSections.clear()
                    if (_uiState.value.contentType == type) {
                        _uiState.update {
                            it.copy(isLoading = false, isRefreshing = false, feed = feed, error = null)
                        }
                    }
                }
                .onFailure { err ->
                    if (_uiState.value.contentType == type) {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                isRefreshing = false,
                                error = err.localizedMessage ?: "无法连接拷贝漫画接口，请在「我的 -> 网络工具箱」切换节点或代理",
                            )
                        }
                    }
                }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenSearch: (ContentType) -> Unit,
    onOpenDetail: (ContentType, String) -> Unit,
    onOpenSectionMore: (String, String) -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val einkMode = com.purecopy.reader.core.ui.LocalEinkMode.current

    // 大屏/横屏统一栅格：先定「满宽能放几列」，再反推横向间距，
    // 这样顶部推荐区与下方板块的列边界完全对齐，且右侧不会留缝
    val configuration = LocalConfiguration.current
    val largeScreenMode by viewModel.largeScreenMode.collectAsState()
    // 平板横屏，或「手机 + 打开大屏模式 + 横屏」都走大屏栅格
    val isWideLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE &&
        (configuration.smallestScreenWidthDp >= 600 || largeScreenMode)
    val metrics = remember(isWideLandscape, configuration.screenWidthDp) {
        if (!isWideLandscape) {
            HomeMetrics(cardWidth = 96.dp, gap = 8.dp, columns = 0)
        } else {
            val contentWidth = configuration.screenWidthDp.dp - 32.dp
            val maxColumns = ((contentWidth + 8.dp) / (96.dp + 8.dp)).toInt().coerceAtLeast(4)
            // N 列 + (N-1) 个间距 = 内容宽度
            val gap = ((contentWidth - 96.dp * maxColumns) / (maxColumns - 1)).coerceAtLeast(0.dp)
            HomeMetrics(cardWidth = 96.dp, gap = gap, columns = maxColumns)
        }
    }

    // 顶部右侧栅格实际展示的书（顺序与 WideHeroBanner 内一致），
    // 下方板块要把它剔除，避免同一本书出现两次
    val gridPool = remember(state.feed.sections, isWideLandscape) {
        state.feed.sections.flatMap { it.items }
            .distinctBy { "${it.contentType}:${it.pathWord}" }
            .take(60)
    }
    val gridItemCount = if (isWideLandscape) (metrics.columns - 3) * 2 else 0
    val gridKeys = remember(gridPool, gridItemCount) {
        if (gridItemCount <= 0) emptySet()
        else gridPool.take(gridItemCount).map { "${it.contentType}:${it.pathWord}" }.toSet()
    }

    LaunchedEffect(isWideLandscape, metrics.columns, gridKeys, state.feed.sections) {
        if (isWideLandscape && metrics.columns > 0) {
            // 多要 2 部作为缓冲，抵消不同板块之间的重叠
            viewModel.fillShortSections(metrics.columns + 2, gridKeys)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    ContentTypeSegmentedBar(
                        selected = state.contentType,
                        onSelect = viewModel::selectType,
                    )
                },
                actions = {
                    IconButton(onClick = { onOpenSearch(state.contentType) }) {
                        Icon(Icons.Rounded.Search, contentDescription = "网络搜索")
                    }
                },
            )
        },
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when {
                state.isLoading -> LoadingBox()
                state.error != null && state.feed.sections.isEmpty() -> {
                    ErrorRetryView(message = state.error!!, onRetry = viewModel::refresh)
                }
                state.feed.sections.isEmpty() && state.feed.banners.isEmpty() -> {
                    EmptyStateView("暂无首页内容", "下拉刷新或在网络工具箱切换域名")
                }
                einkMode -> {
                    // 墨水屏：无横幅、无横向滑动、按钮整页翻
                    EinkHomeFeed(
                        sections = state.feed.sections,
                        onOpenDetail = onOpenDetail,
                    )
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        if (state.feed.banners.isNotEmpty()) {
                            item(key = "banners_${state.contentType}") {
                                HeroBannerCarousel(
                                    banners = state.feed.banners,
                                    recommendations = gridPool,
                                    metrics = metrics,
                                    onClick = { onOpenDetail(it.contentType, it.pathWord) },
                                )
                            }
                        }

                        // 大屏横屏：第一块（推荐/人气推荐）已经在顶部右侧栅格里出现，
                        // 下方不再重复列出；竖屏与手机保持原样
                        items(
                            if (isWideLandscape && state.feed.banners.isNotEmpty()) {
                                state.feed.sections.drop(1)
                                    .map { section ->
                                        section.copy(items = section.items.filterNot {
                                            "${it.contentType}:${it.pathWord}" in gridKeys
                                        })
                                    }
                                    .filter { it.items.isNotEmpty() }
                            } else {
                                state.feed.sections
                            },
                            key = { "${state.contentType}_${it.key.ifBlank { it.title }}" },
                        ) { section ->
                            val sectionId = "${state.contentType}_${section.key.ifBlank { section.title }}"
                            val isCollapsed = sectionId in state.collapsedSectionKeys
                            val chevronRotation by animateFloatAsState(
                                targetValue = if (isCollapsed) 180f else 0f,
                                label = "section_chevron",
                            )

                            Column {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = section.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (section.key.isNotBlank()) {
                                        Row(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { onOpenSectionMore(section.key, section.title) }
                                                .padding(horizontal = 8.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = "更多",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.Medium,
                                            )
                                            Icon(
                                                imageVector = Icons.Rounded.ChevronRight,
                                                contentDescription = "查看更多",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { viewModel.toggleSectionCollapsed(sectionId) },
                                        modifier = Modifier.size(36.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.KeyboardArrowUp,
                                            contentDescription = if (isCollapsed) "展开" else "收起",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.rotate(chevronRotation),
                                        )
                                    }
                                }

                                AnimatedVisibility(
                                    visible = !isCollapsed,
                                    enter = expandVertically() + fadeIn(),
                                    exit = shrinkVertically() + fadeOut(),
                                ) {
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                                        horizontalArrangement = Arrangement.spacedBy(metrics.gap),
                                    ) {
                                        items(section.items, key = { "${sectionId}_${it.pathWord}" }) { work ->
                                            WorkGridCard(
                                                work = work,
                                                onClick = { onOpenDetail(work.contentType, work.pathWord) },
                                                modifier = Modifier.width(metrics.cardWidth),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class HomeMetrics(
    val cardWidth: Dp,
    val gap: Dp,
    /** 满宽能放几列；0 表示非大屏横屏（沿用手机布局） */
    val columns: Int = 0,
)

@Composable
private fun HeroBannerCarousel(
    banners: List<WorkSummary>,
    recommendations: List<WorkSummary> = emptyList(),
    metrics: HomeMetrics = HomeMetrics(96.dp, 8.dp),
    onClick: (WorkSummary) -> Unit,
) {
    // 平板横屏：横幅放左上、右侧列推荐（B 站网页端那种排布），
    // 竖屏与手机保持原来的单列大图，不做任何改动。
    val configuration = LocalConfiguration.current
    val isTabletLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE &&
        configuration.smallestScreenWidthDp >= 600
    if (isTabletLandscape) {
        WideHeroBanner(
            banners = banners,
            recommendations = recommendations,
            metrics = metrics,
            onClick = onClick,
        )
        return
    }
    val pagerState = rememberPagerState(pageCount = { banners.size })
    LaunchedEffect(banners.size) {
        if (banners.size <= 1) return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(4500L)
            val next = (pagerState.currentPage + 1) % banners.size
            pagerState.animateScrollToPage(next)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(horizontal = 16.dp),
            pageSpacing = 12.dp,
            modifier = Modifier.fillMaxWidth(),
        ) { page ->
            val item = banners[page]
            val subtitle = rememberBannerSubtitle(item)
            // 横幅高度按 1.62 比例，但不超过屏幕高度的 42%：
            // 平板/横屏下不再把首屏占满，标题与推荐语始终看得见
            val configuration = LocalConfiguration.current
            val bannerWidth = (configuration.screenWidthDp - 32).dp
            val bannerMaxHeight = (configuration.screenHeightDp * 0.42f).dp
            val bannerHeight = minOf(bannerWidth / 1.62f, bannerMaxHeight)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(bannerHeight)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable { onClick(item) },
            ) {
                // Horizontal editorial banners (/recommend/) center cleanly; vertical book covers bias upward for faces
                val isWideBanner = item.cover.contains("/recommend/")
                AsyncImage(
                    model = item.cover,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    alignment = if (isWideBanner) Alignment.Center else BiasAlignment(horizontalBias = 0f, verticalBias = -0.58f),
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to Color.Transparent,
                                    0.38f to Color.Black.copy(alpha = 0.42f),
                                    1.0f to Color.Black.copy(alpha = 0.84f),
                                ),
                            )
                        )
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Column {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (subtitle.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.86f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        if (banners.size > 1) {
            Spacer(Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(banners.size) { index ->
                    val active = pagerState.currentPage == index
                    val width by animateDpAsState(
                        targetValue = if (active) 20.dp else 6.dp,
                        label = "indicator_width",
                    )
                    Box(
                        modifier = Modifier
                            .height(6.dp)
                            .width(width)
                            .clip(CircleShape)
                            .background(
                                if (active) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                                }
                            ),
                    )
                }
            }
        }
    }
}

private fun rememberBannerSubtitle(item: WorkSummary): String {
    if (item.brief.isNotBlank()) return item.brief
    val parts = buildList {
        if (item.authors.isNotEmpty()) add(item.authors.joinToString(" / "))
        item.lastChapterName?.takeIf { it.isNotBlank() }?.let { add("更新至 $it") }
        if (item.statusDisplay.isNotBlank()) add(item.statusDisplay)
    }
    return parts.joinToString(" · ")
}

/**
 * 平板横屏专用横幅布局：左侧大图（完整可见、不裁切）+ 右侧推荐列。
 *
 * 尺寸全部由可用宽高推算：
 * - 左块宽度 = 62%，右侧留 38%；
 * - 横幅高度按 16:9 取，但不超过可用高度的 78%，避免在窄高度窗口里把下方板块挤没；
 * - 右侧推荐固定 4 条，每条按可用高度均分，屏幕越高行越高，不会出现「一块大空白」。
 */
@Composable
private fun WideHeroBanner(
    banners: List<WorkSummary>,
    recommendations: List<WorkSummary>,
    metrics: HomeMetrics,
    onClick: (WorkSummary) -> Unit,
) {
    val pagerState = rememberPagerState(pageCount = { banners.size })
    LaunchedEffect(banners.size) {
        if (banners.size <= 1) return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(4500L)
            pagerState.animateScrollToPage((pagerState.currentPage + 1) % banners.size)
        }
    }

    // 高度对齐「两个普通书格」：右侧推荐刚好两行，视觉上不会一大一小
    val cardWidth = metrics.cardWidth
    // WorkGridCard 的封面比例 0.73，另加标题区约 34dp
    val cardHeight = cardWidth / 0.73f + 34.dp
    val rowGap = metrics.gap
    val bandHeight = cardHeight * 2 + rowGap
    // 横幅宽度吸附到「整列」：3 列宽（含列间间距），右侧剩余列数因此是整数，
    // 既铺满不回缝，又能和下方板块的列边界对齐
    val bannerColumns = 3
    val bannerWidth = cardWidth * bannerColumns + metrics.gap * (bannerColumns - 1)
    val rightColumns = (metrics.columns - bannerColumns).coerceAtLeast(1)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(bandHeight)
            // 左右留白与下方板块完全一致，最后一列才能贴着同一列边界
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HorizontalPager(
            state = pagerState,
            pageSpacing = 10.dp,
            modifier = Modifier
                .width(bannerWidth)
                .fillMaxHeight(),
        ) { page ->
            val item = banners[page]
            val subtitle = rememberBannerSubtitle(item)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable { onClick(item) },
            ) {
                // 底图：同一张图铺满 + 虚化，填掉「宽图放进竖框」留出的空边
                AsyncImage(
                    model = item.cover,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alpha = 0.5f,
                    modifier = Modifier
                        .fillMaxSize()
                        .blur(24.dp),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.28f)),
                )
                // 主图：Fit 完整显示，不裁切
                AsyncImage(
                    model = item.cover,
                    contentDescription = item.title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to Color.Transparent,
                                    0.5f to Color.Black.copy(alpha = 0.5f),
                                    1.0f to Color.Black.copy(alpha = 0.85f),
                                ),
                            )
                        )
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Column {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (subtitle.isNotBlank()) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.85f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (banners.size > 1) {
                    Text(
                        text = "${page + 1}/${banners.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.9f),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black.copy(alpha = 0.4f))
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
        }

        // 右侧：推荐两行，按可用宽度算出「能放几列」，再取列数 ×2 把它填满，
        // 避免尾部留出半列空白（看起来像少了几列内容）
        // 右侧推荐：列数 = 总列数 - 横幅占用的列数，第二行由 Grid 自动补齐
        LazyHorizontalGrid(
            rows = GridCells.Fixed(2),
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            horizontalArrangement = Arrangement.spacedBy(metrics.gap),
            verticalArrangement = Arrangement.spacedBy(rowGap),
        ) {
            items(
                recommendations.take(rightColumns * 2),
                key = { "${it.contentType}:${it.pathWord}" },
            ) { work ->
                WorkGridCard(
                    work = work,
                    onClick = { onClick(work) },
                    modifier = Modifier.width(cardWidth),
                )
            }
        }
    }
}
