package com.purecopy.reader.feature.home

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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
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
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()
    private val cache = mutableMapOf<ContentType, HomeFeed>()

    init {

        viewModelScope.launch {

            AppEvents.t2sVersion.drop(1).collect { refresh() }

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

    private fun load(type: ContentType, forceRefresh: Boolean) {
        val cached = cache[type]
        if (!forceRefresh && cached != null) {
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
                                    onClick = { onOpenDetail(it.contentType, it.pathWord) },
                                )
                            }
                        }

                        items(state.feed.sections, key = { "${state.contentType}_${it.key.ifBlank { it.title }}" }) { section ->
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
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        items(section.items, key = { "${sectionId}_${it.pathWord}" }) { work ->
                                            WorkGridCard(
                                                work = work,
                                                onClick = { onOpenDetail(work.contentType, work.pathWord) },
                                                modifier = Modifier.width(96.dp),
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

@Composable
private fun HeroBannerCarousel(
    banners: List<WorkSummary>,
    onClick: (WorkSummary) -> Unit,
) {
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
