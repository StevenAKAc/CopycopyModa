package com.purecopy.reader.feature.main

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Leaderboard
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.foundation.background
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.purecopy.reader.core.ui.AppSnackbarController
import com.purecopy.reader.core.ui.LocalAppSnackbar
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.feature.bookshelf.BookshelfScreen
import com.purecopy.reader.feature.category.CategoryScreen
import com.purecopy.reader.feature.detail.DetailScreen
import com.purecopy.reader.feature.download.DownloadScreen
import com.purecopy.reader.feature.home.HomeScreen
import com.purecopy.reader.feature.home.HomeSectionMoreScreen
import com.purecopy.reader.feature.profile.BackupWebDavScreen
import com.purecopy.reader.feature.profile.DetailCacheSettingsScreen
import com.purecopy.reader.feature.profile.NetworkToolboxScreen
import com.purecopy.reader.feature.profile.ProfileScreen
import com.purecopy.reader.feature.profile.HistoryScreen
import com.purecopy.reader.feature.profile.ReadingStatsScreen
import com.purecopy.reader.feature.rank.RankScreen
import com.purecopy.reader.feature.reader.manga.MangaReaderScreen
import com.purecopy.reader.feature.reader.novel.NovelReaderScreen
import com.purecopy.reader.feature.search.SearchScreen
import com.purecopy.reader.feature.tag.TagWorksScreen
import kotlinx.serialization.Serializable

// Type-safe routes
@Serializable data object HomeRoute
@Serializable data object CategoryRoute
@Serializable data object RankRoute
@Serializable data object BookshelfRoute
@Serializable data object ProfileRoute

@Serializable data class SearchRoute(val initialType: String, val initialKeyword: String = "")
@Serializable data class HomeSectionMoreRoute(val sectionKey: String, val sectionTitle: String)
@Serializable data class DetailRoute(val contentType: String, val pathWord: String)
@Serializable data class MangaReaderRoute(
    val pathWord: String,
    val chapterId: String,
    val workTitle: String,
    val workCover: String,
)
@Serializable data class NovelReaderRoute(
    val pathWord: String,
    val volumeId: String,
    val workTitle: String,
    val workCover: String,
)
@Serializable data object DownloadsRoute
@Serializable data object NetworkToolboxRoute
@Serializable data object BackupWebDavRoute
@Serializable data object HistoryRoute
@Serializable data object ReadingStatsRoute
@Serializable data object CacheSettingsRoute
@Serializable data class TagWorksRoute(
    val contentType: String,
    val tagPathWord: String,
    val label: String,
)

private data class BottomTab(
    val route: Any,
    val label: String,
    val icon: ImageVector,
)

private val TopLevelTabs = listOf(
    BottomTab(HomeRoute, "首页", Icons.Rounded.Home),
    BottomTab(CategoryRoute, "分类", Icons.Rounded.Category),
    BottomTab(RankRoute, "排行", Icons.Rounded.Leaderboard),
    BottomTab(BookshelfRoute, "书架", Icons.Rounded.AutoStories),
    BottomTab(ProfileRoute, "我的", Icons.Rounded.Person),
)

@Composable
fun PureCopyRoot(einkMode: Boolean = false) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    // 全局横幅宿主：页面切换时不随页面销毁，倒计时不会「暂停后重来」
    val snackbarHostState = remember { SnackbarHostState() }
    val snackbarScope = rememberCoroutineScope()
    val snackbar = remember(snackbarHostState) { AppSnackbarController(snackbarHostState, snackbarScope) }

    // 导航节流：只挡「同一瞬间的重复点击」，正常操作不受影响
    var lastNavigateAt by remember { mutableLongStateOf(0L) }
    // 详情页刚打开的时间戳：用来挡住连点第二下误触「续读/开始阅读」
    var lastDetailNavAt by remember { mutableLongStateOf(0L) }

    fun navigate(route: Any) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastNavigateAt < 150L) return
        lastNavigateAt = now
        navController.navigate(route)
    }

    val showBottomBar = TopLevelTabs.any { tab ->
        currentDestination?.hasRoute(tab.route::class) == true
    }

    fun openDetail(type: ContentType, pathWord: String) {
        lastDetailNavAt = SystemClock.elapsedRealtime()
        navigate(DetailRoute(type.name, pathWord))
    }

    fun openReader(type: ContentType, pathWord: String, chapterId: String, title: String, cover: String) {
        // 第一道闸：点作品那一下之后的 400ms 内不响应（挡住手快连点的第二下）。
        // 第二道闸在 DetailScreen：内容真正落屏后再等 INSTANT/LATE_ARM_MS 才接受点击，
        // 因为详情等网络时按钮可能要 1.9–4.8s 才出现，这道 400ms 早就过期了。
        if (SystemClock.elapsedRealtime() - lastDetailNavAt < 400L) return
        when (type) {
            ContentType.MANGA -> navigate(MangaReaderRoute(pathWord, chapterId, title, cover))
            ContentType.NOVEL -> navigate(NovelReaderRoute(pathWord, chapterId, title, cover))
        }
    }

    fun openTag(type: ContentType, tagPathWord: String, tagName: String) {
        navigate(TagWorksRoute(type.name, tagPathWord, tagName))
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (showBottomBar) {
                Column {
                    // 墨水屏：顶部一条实线分隔，去掉 Material 的浮起与阴影
                    if (einkMode) {
                        HorizontalDivider(thickness = 1.dp, color = Color(0xFF000000))
                    }
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = if (einkMode) 0.dp else NavigationBarDefaults.Elevation,
                        // 墨水屏：导航条压矮一点，把高度让给内容区
                        modifier = if (einkMode) Modifier.height(64.dp) else Modifier,
                    ) {
                        TopLevelTabs.forEach { tab ->
                            val selected = currentDestination?.hasRoute(tab.route::class) == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                // 墨水屏：当前页用「黑底图标 + 黑色粗标签」标出来，一眼能看出在哪一屏；
                                // 其余用灰阶，不做颜色区分
                                colors = if (einkMode) {
                                    NavigationBarItemDefaults.colors(
                                        selectedIconColor = Color(0xFFFFFFFF),
                                        selectedTextColor = Color(0xFF000000),
                                        indicatorColor = Color(0xFF000000),
                                        unselectedIconColor = Color(0xFF6B6B6B),
                                        unselectedTextColor = Color(0xFF3C3C3C),
                                    )
                                } else {
                                    NavigationBarItemDefaults.colors()
                                },
                                icon = {
                                    Icon(
                                        tab.icon,
                                        contentDescription = tab.label,
                                        modifier = Modifier.size(if (einkMode) 26.dp else 24.dp),
                                    )
                                },
                                label = {
                                    Text(
                                        tab.label,
                                        fontSize = if (einkMode) 14.sp else 12.sp,
                                        fontWeight = if (einkMode && selected) FontWeight.Bold
                                        else if (einkMode) FontWeight.Normal
                                        else FontWeight.Normal,
                                    )
                                },
                            )
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = if (showBottomBar) innerPadding.calculateBottomPadding() else androidx.compose.ui.unit.Dp(0f)),
        ) {
            CompositionLocalProvider(LocalAppSnackbar provides snackbar) {
                NavHost(
                    navController = navController,
                    startDestination = HomeRoute,
                    // 墨水屏不做转场动画：一屏刷新本来就慢，动画只是拖时间
                    // 普通包沿用导航库默认的 700ms 淡入淡出；墨水屏直接不转场
                    enterTransition = { if (einkMode) EnterTransition.None else fadeIn(tween(700)) },
                    exitTransition = { if (einkMode) ExitTransition.None else fadeOut(tween(700)) },
                    popEnterTransition = { if (einkMode) EnterTransition.None else fadeIn(tween(700)) },
                    popExitTransition = { if (einkMode) ExitTransition.None else fadeOut(tween(700)) },
                ) {
                composable<HomeRoute> {
                    HomeScreen(
                        onOpenSearch = { type -> navigate(SearchRoute(type.name)) },
                        onOpenDetail = ::openDetail,
                        onOpenSectionMore = { key, title -> navigate(HomeSectionMoreRoute(key, title)) },
                    )
                }
                composable<HomeSectionMoreRoute> { entry ->
                    val args = entry.toRoute<HomeSectionMoreRoute>()
                    HomeSectionMoreScreen(
                        sectionKey = args.sectionKey,
                        sectionTitle = args.sectionTitle,
                        onBack = { navController.popBackStack() },
                        onOpenDetail = ::openDetail,
                    )
                }
                composable<CategoryRoute> {
                    CategoryScreen(
                        onOpenSearch = { type -> navigate(SearchRoute(type.name)) },
                        onOpenDetail = ::openDetail,
                    )
                }
                composable<RankRoute> {
                    RankScreen(
                        onOpenSearch = { type -> navigate(SearchRoute(type.name)) },
                        onOpenDetail = ::openDetail,
                    )
                }
                composable<BookshelfRoute> {
                    BookshelfScreen(onOpenDetail = ::openDetail)
                }
                composable<ProfileRoute> {
                    ProfileScreen(
                        onOpenDownloads = { navigate(DownloadsRoute) },
                        onOpenNetworkToolbox = { navigate(NetworkToolboxRoute) },
                        onOpenBackup = { navigate(BackupWebDavRoute) },
                        onOpenHistory = { navigate(HistoryRoute) },
                        onOpenStats = { navigate(ReadingStatsRoute) },
                        onOpenCacheSettings = { navigate(CacheSettingsRoute) },
                        onOpenDetail = ::openDetail,
                    )
                }
                composable<SearchRoute> { entry ->
                    val args = entry.toRoute<SearchRoute>()
                    val type = runCatching { ContentType.valueOf(args.initialType) }.getOrDefault(ContentType.MANGA)
                    SearchScreen(
                        initialType = type,
                        initialKeyword = args.initialKeyword,
                        onBack = { navController.popBackStack() },
                        onOpenDetail = ::openDetail,
                    )
                }
                composable<DetailRoute> { entry ->
                    val args = entry.toRoute<DetailRoute>()
                    val type = runCatching { ContentType.valueOf(args.contentType) }.getOrDefault(ContentType.MANGA)
                    DetailScreen(
                        contentType = type,
                        pathWord = args.pathWord,
                        onBack = { navController.popBackStack() },
                        onOpenReader = ::openReader,
                        onOpenTag = ::openTag,
                        onSearchAuthor = { type, name -> navigate(SearchRoute(type.name, name)) },
                    )
                }
                composable<TagWorksRoute> { entry ->
                    val args = entry.toRoute<TagWorksRoute>()
                    val type = runCatching { ContentType.valueOf(args.contentType) }.getOrDefault(ContentType.MANGA)
                    TagWorksScreen(
                        contentType = type,
                        tagPathWord = args.tagPathWord,
                        tagLabel = args.label,
                        onBack = { navController.popBackStack() },
                        onOpenDetail = ::openDetail,
                    )
                }
                composable<MangaReaderRoute> { entry ->
                    val args = entry.toRoute<MangaReaderRoute>()
                    MangaReaderScreen(
                        pathWord = args.pathWord,
                        chapterId = args.chapterId,
                        workTitle = args.workTitle,
                        workCover = args.workCover,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable<NovelReaderRoute> { entry ->
                    val args = entry.toRoute<NovelReaderRoute>()
                    NovelReaderScreen(
                        pathWord = args.pathWord,
                        volumeId = args.volumeId,
                        workTitle = args.workTitle,
                        workCover = args.workCover,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable<DownloadsRoute> {
                    DownloadScreen(
                        onBack = { navController.popBackStack() },
                        onOpenReader = ::openReader,
                    )
                }
                composable<NetworkToolboxRoute> {
                    NetworkToolboxScreen(onBack = { navController.popBackStack() })
                }
                composable<HistoryRoute> {
                    HistoryScreen(
                        onBack = { navController.popBackStack() },
                        onOpenDetail = ::openDetail,
                    )
                }
                composable<ReadingStatsRoute> {
                    ReadingStatsScreen(onBack = { navController.popBackStack() })
                }
                composable<CacheSettingsRoute> {
                    DetailCacheSettingsScreen(onBack = { navController.popBackStack() })
                }
                    composable<BackupWebDavRoute> {
                        BackupWebDavScreen(onBack = { navController.popBackStack() })
                    }
                }
            }
        }
    }
}
