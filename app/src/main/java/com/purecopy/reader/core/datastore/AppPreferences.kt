package com.purecopy.reader.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "purecopy_prefs")

@Serializable
enum class ThemeMode { SYSTEM, LIGHT, DARK }

@Serializable
enum class MangaReadMode(val label: String) {
    WEBTOON("条漫竖滑"),
    LEFT_TO_RIGHT("左到右翻页"),
    RIGHT_TO_LEFT("日漫右到左"),
}

@Serializable
enum class NovelPageMode(val label: String) {
    SCROLL("上下滚动"),
    SLIDE("左右平移"),
    COVER("覆盖翻页"),
}

@Serializable
enum class NovelThemePreset(
    val label: String,
    val backgroundHex: Long,
    val textHex: Long,
) {
    PAPER("纯白纸张", 0xFFFFFFFF, 0xFF1F2329),
    PARCHMENT("暖色羊皮", 0xFFF5ECD7, 0xFF3A2E20),
    GREEN("护眼豆沙", 0xFFCDE8D1, 0xFF1E3323),
    DARK("柔和暗夜", 0xFF1C1F24, 0xFFCFD6DF),
    AMOLED("纯黑省电", 0xFF000000, 0xFFB8C0CC),
}

@Serializable
enum class ProxyMode(val label: String) {
    NONE("直连 / 系统代理"),
    HTTP("HTTP 代理"),
    SOCKS5("SOCKS5 代理"),
}

@Serializable
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** 墨水屏包默认关闭 Material You 动态取色（墨水屏上无意义） */
    val dynamicColor: Boolean = !com.purecopy.reader.BuildConfig.EINK_VARIANT,
    val convertTraditionalToSimplified: Boolean = true,
    val novelConvertT2S: Boolean = true,
    // Network toolbox
    val apiHost: String = "api.copy202601.com",
    val webHost: String = "copy4000.com",
    val cdnRegion: Int = 1, // 1 = Mainland, 0 = Overseas
    val appVersion: String = "3.1.1",
    val versionCode: String = "85",
    val optionalAuthKey: String = "",
    val proxyMode: ProxyMode = ProxyMode.NONE,
    val proxyHost: String = "127.0.0.1",
    val proxyPort: Int = 7890,
    val enableWebViewFallback: Boolean = true,
    val allowInsecureTls: Boolean = false,
    val enableSmartDoh: Boolean = false,
    val deviceId: String = "",
    // 导出默认目录（以开关方式启用，可随时清除）
    val exportUseDefaultDir: Boolean = false,
    val exportDefaultDirUri: String = "",
    /** 备份导出/WebDAV 上传使用 AES-256-GCM 加密（仅本应用可恢复；导入自动识别明文/密文） */
    val backupEncrypt: Boolean = false,
    // Manga reader
    val mangaReadMode: MangaReadMode = MangaReadMode.WEBTOON,
    val mangaVolumeKeyTurn: Boolean = true,
    val mangaKeepScreenOn: Boolean = true,
    val mangaShowStatusBar: Boolean = true,
    /** 左右翻页时一次显示两页（宽屏生效） */
    val mangaDoublePage: Boolean = false,
    // Novel reader
    val novelPageMode: NovelPageMode = NovelPageMode.SLIDE,
    val novelTheme: NovelThemePreset = NovelThemePreset.PARCHMENT,
    val novelFontSizeSp: Float = 18f,
    val novelLineHeightMultiplier: Float = 1.65f,
    val novelParagraphSpacingDp: Float = 12f,
    val novelHorizontalPaddingDp: Float = 20f,
    val novelUseSerifFont: Boolean = false,
    /**
     * 正文字重：300 细 / 500 标准 / 800 加粗 / 950 特粗（与 NovelFonts.options 一致）。
     * 跳过 700：部分厂商可变字体把 600/700 映射到同一字重，与 500 的差距会被压缩得看不清。
     */
    val novelFontWeight: Int = 500,
    val novelCustomFontPath: String = "",
    val novelVolumeKeyTurn: Boolean = true,
    // Bookshelf
    val bookshelfSort: String = "TIME",
    val bookshelfOnlyUpdate: Boolean = false,
    val bookshelfSortAsc: Boolean = false,
    /** 大屏模式：平板布局 + 锁定当前方向（禁用自动旋转） */
    val largeScreenMode: Boolean = false,
    /**
     * 墨水屏模式：去动画 / 去涟漪 / 去横幅 / 一级界面按钮整页翻页 / 黑白灰高对比。
     * 墨水屏专用包里默认打开（BuildConfig.EINK_VARIANT），普通包可在设置里手动开关。
     */
    val einkMode: Boolean = com.purecopy.reader.BuildConfig.EINK_VARIANT,
    /** 详情页缓存池上限（部），漫画与轻小说共池 */
    val detailCacheLimit: Int = 12,
    /**
     * 同时下载的章节数（1–16，默认 8）。
     * 以前一次把几百话全塞给 WorkManager，实际并行数不受控，既容易失败又抢前台带宽。
     */
    val downloadParallelism: Int = 8,
    // Account (optional)
    val copyToken: String = "",
    val copyUsername: String = "",
    val copyNickname: String = "",
    val copyAvatar: String = "",
    // WebDAV
    val webDavUrl: String = "",
    val webDavUsername: String = "",
    val webDavPassword: String = "",
    val webDavRemoteDir: String = "CopycopyModa",
) {
    val isLoggedIn: Boolean get() = copyToken.isNotBlank()
}

@Singleton
class AppPreferencesRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val T2S_GLOBAL = booleanPreferencesKey("t2s_global")
        val T2S_NOVEL = booleanPreferencesKey("t2s_novel")
        val API_HOST = stringPreferencesKey("api_host")
        val WEB_HOST = stringPreferencesKey("web_host")
        val CDN_REGION = intPreferencesKey("cdn_region")
        val APP_VERSION = stringPreferencesKey("app_version")
        val VERSION_CODE = stringPreferencesKey("version_code")
        val AUTH_KEY = stringPreferencesKey("optional_auth_key")
        val PROXY_MODE = stringPreferencesKey("proxy_mode")
        val PROXY_HOST = stringPreferencesKey("proxy_host")
        val PROXY_PORT = intPreferencesKey("proxy_port")
        val WEBVIEW_FALLBACK = booleanPreferencesKey("webview_fallback")
        val ALLOW_INSECURE_TLS = booleanPreferencesKey("allow_insecure_tls")
        val SMART_DOH = booleanPreferencesKey("smart_doh")
        val DEVICE_ID = stringPreferencesKey("device_id")

        val MANGA_MODE = stringPreferencesKey("manga_read_mode")
        val MANGA_VOL_KEY = booleanPreferencesKey("manga_vol_key")
        val MANGA_SCREEN_ON = booleanPreferencesKey("manga_screen_on")
        val MANGA_STATUS_BAR = booleanPreferencesKey("manga_status_bar")
        val MANGA_DOUBLE_PAGE = booleanPreferencesKey("manga_double_page")
        val EXPORT_USE_DEFAULT_DIR = booleanPreferencesKey("export_use_default_dir")
        val EXPORT_DEFAULT_DIR_URI = stringPreferencesKey("export_default_dir_uri")
        val BACKUP_ENCRYPT = booleanPreferencesKey("backup_encrypt")

        val NOVEL_PAGE_MODE = stringPreferencesKey("novel_page_mode")
        val NOVEL_THEME = stringPreferencesKey("novel_theme")
        val NOVEL_FONT_SIZE = floatPreferencesKey("novel_font_size")
        val NOVEL_LINE_HEIGHT = floatPreferencesKey("novel_line_height")
        val NOVEL_PARA_SPACING = floatPreferencesKey("novel_para_spacing")
        val NOVEL_H_PADDING = floatPreferencesKey("novel_h_padding")
        val NOVEL_SERIF = booleanPreferencesKey("novel_serif")
        val NOVEL_FONT_WEIGHT = intPreferencesKey("novel_font_weight")
        val NOVEL_CUSTOM_FONT = stringPreferencesKey("novel_custom_font")
        val NOVEL_VOL_KEY = booleanPreferencesKey("novel_vol_key")

        val BOOKSHELF_SORT = stringPreferencesKey("bookshelf_sort")
        val BOOKSHELF_ONLY_UPDATE = booleanPreferencesKey("bookshelf_only_update")
        val BOOKSHELF_SORT_ASC = booleanPreferencesKey("bookshelf_sort_asc")
        val LARGE_SCREEN_MODE = booleanPreferencesKey("large_screen_mode")
        val EINK_MODE = booleanPreferencesKey("eink_mode")
        val DETAIL_CACHE_LIMIT = intPreferencesKey("detail_cache_limit")
        val DOWNLOAD_PARALLELISM = intPreferencesKey("download_parallelism")

        val COPY_TOKEN = stringPreferencesKey("copy_token")
        val COPY_USERNAME = stringPreferencesKey("copy_username")
        val COPY_NICKNAME = stringPreferencesKey("copy_nickname")
        val COPY_AVATAR = stringPreferencesKey("copy_avatar")

        val WEBDAV_URL = stringPreferencesKey("webdav_url")
        val WEBDAV_USER = stringPreferencesKey("webdav_user")
        val WEBDAV_PASS = stringPreferencesKey("webdav_pass")
        val WEBDAV_DIR = stringPreferencesKey("webdav_dir")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        AppSettings(
            themeMode = p[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
            dynamicColor = if (com.purecopy.reader.BuildConfig.EINK_VARIANT) false else (p[Keys.DYNAMIC_COLOR] ?: true),
            convertTraditionalToSimplified = p[Keys.T2S_GLOBAL] ?: true,
            novelConvertT2S = p[Keys.T2S_NOVEL] ?: true,
            apiHost = p[Keys.API_HOST]
                ?.takeIf { it.isNotBlank() && it !in com.purecopy.reader.core.network.CopyMangaDefaults.DEAD_LEGACY_HOSTS }
                ?: com.purecopy.reader.core.network.CopyMangaDefaults.DEFAULT_API_HOST,
            webHost = p[Keys.WEB_HOST]
                ?.takeIf { it.isNotBlank() && it != "www.2025copy.com" }
                ?: com.purecopy.reader.core.network.CopyMangaDefaults.DEFAULT_WEB_HOST,
            cdnRegion = p[Keys.CDN_REGION] ?: 1,
            appVersion = p[Keys.APP_VERSION]?.takeIf { it.isNotBlank() && it != "3.0.6" }
                ?: com.purecopy.reader.core.network.CopyMangaDefaults.DEFAULT_APP_VERSION,
            versionCode = p[Keys.VERSION_CODE]?.takeIf { it.isNotBlank() && it != "306" && it != "311" }
                ?: com.purecopy.reader.core.network.CopyMangaDefaults.DEFAULT_VERSION_CODE,
            optionalAuthKey = p[Keys.AUTH_KEY] ?: "",
            proxyMode = p[Keys.PROXY_MODE]?.let { runCatching { ProxyMode.valueOf(it) }.getOrNull() } ?: ProxyMode.NONE,
            proxyHost = p[Keys.PROXY_HOST] ?: "127.0.0.1",
            proxyPort = p[Keys.PROXY_PORT] ?: 7890,
            enableWebViewFallback = p[Keys.WEBVIEW_FALLBACK] ?: true,
            allowInsecureTls = p[Keys.ALLOW_INSECURE_TLS] ?: false,
            enableSmartDoh = p[Keys.SMART_DOH] ?: false,
            deviceId = p[Keys.DEVICE_ID] ?: "",
            mangaReadMode = p[Keys.MANGA_MODE]?.let { runCatching { MangaReadMode.valueOf(it) }.getOrNull() } ?: MangaReadMode.WEBTOON,
            mangaVolumeKeyTurn = p[Keys.MANGA_VOL_KEY] ?: true,
            mangaKeepScreenOn = p[Keys.MANGA_SCREEN_ON] ?: true,
            mangaShowStatusBar = p[Keys.MANGA_STATUS_BAR] ?: true,
            mangaDoublePage = p[Keys.MANGA_DOUBLE_PAGE] ?: false,
            exportUseDefaultDir = p[Keys.EXPORT_USE_DEFAULT_DIR] ?: false,
            exportDefaultDirUri = p[Keys.EXPORT_DEFAULT_DIR_URI] ?: "",
            backupEncrypt = p[Keys.BACKUP_ENCRYPT] ?: false,
            novelPageMode = p[Keys.NOVEL_PAGE_MODE]?.let { runCatching { NovelPageMode.valueOf(it) }.getOrNull() } ?: NovelPageMode.SLIDE,
            novelTheme = p[Keys.NOVEL_THEME]?.let { runCatching { NovelThemePreset.valueOf(it) }.getOrNull() } ?: NovelThemePreset.PARCHMENT,
            novelFontSizeSp = p[Keys.NOVEL_FONT_SIZE] ?: 18f,
            novelLineHeightMultiplier = p[Keys.NOVEL_LINE_HEIGHT] ?: 1.65f,
            novelParagraphSpacingDp = p[Keys.NOVEL_PARA_SPACING] ?: 12f,
            novelHorizontalPaddingDp = p[Keys.NOVEL_H_PADDING] ?: 20f,
            novelUseSerifFont = p[Keys.NOVEL_SERIF] ?: false,
            novelFontWeight = normalizeFontWeight(p[Keys.NOVEL_FONT_WEIGHT] ?: 500),
            novelCustomFontPath = p[Keys.NOVEL_CUSTOM_FONT] ?: "",
            novelVolumeKeyTurn = p[Keys.NOVEL_VOL_KEY] ?: true,
            bookshelfSort = p[Keys.BOOKSHELF_SORT] ?: "TIME",
            bookshelfOnlyUpdate = p[Keys.BOOKSHELF_ONLY_UPDATE] ?: false,
            bookshelfSortAsc = p[Keys.BOOKSHELF_SORT_ASC] ?: false,
            largeScreenMode = p[Keys.LARGE_SCREEN_MODE] ?: false,
            einkMode = p[Keys.EINK_MODE] ?: com.purecopy.reader.BuildConfig.EINK_VARIANT,
            detailCacheLimit = p[Keys.DETAIL_CACHE_LIMIT] ?: 12,
            downloadParallelism = (p[Keys.DOWNLOAD_PARALLELISM] ?: 8).coerceIn(1, 16),
            copyToken = p[Keys.COPY_TOKEN] ?: "",
            copyUsername = p[Keys.COPY_USERNAME] ?: "",
            copyNickname = p[Keys.COPY_NICKNAME] ?: "",
            copyAvatar = p[Keys.COPY_AVATAR] ?: "",
            webDavUrl = p[Keys.WEBDAV_URL] ?: "",
            webDavUsername = p[Keys.WEBDAV_USER] ?: "",
            webDavPassword = p[Keys.WEBDAV_PASS] ?: "",
            webDavRemoteDir = p[Keys.WEBDAV_DIR]?.takeIf { it.isNotBlank() } ?: "CopycopyModa",
        )
    }

    suspend fun current(): AppSettings = settings.first()

    suspend fun ensureDeviceId(): String {
        val cur = current().deviceId
        if (cur.isNotBlank()) return cur
        val generated = UUID.randomUUID().toString().replace("-", "").take(16)
        context.dataStore.edit { it[Keys.DEVICE_ID] = generated }
        return generated
    }

    suspend fun updateTheme(mode: ThemeMode, dynamicColor: Boolean) {
        context.dataStore.edit {
            it[Keys.THEME_MODE] = mode.name
            it[Keys.DYNAMIC_COLOR] = if (com.purecopy.reader.BuildConfig.EINK_VARIANT) false else dynamicColor
        }
    }

    suspend fun updateT2S(global: Boolean, novel: Boolean) {
        context.dataStore.edit {
            it[Keys.T2S_GLOBAL] = global
            it[Keys.T2S_NOVEL] = novel
        }
    }

    suspend fun updateNetwork(
        apiHost: String,
        webHost: String,
        cdnRegion: Int,
        appVersion: String,
        proxyMode: ProxyMode,
        proxyHost: String,
        proxyPort: Int,
        enableWebViewFallback: Boolean,
        optionalAuthKey: String,
        allowInsecureTls: Boolean = false,
        enableSmartDoh: Boolean = true,
    ) {
        context.dataStore.edit {
            it[Keys.API_HOST] = apiHost.trim().removePrefix("https://").removePrefix("http://").trimEnd('/')
            it[Keys.WEB_HOST] = webHost.trim().removePrefix("https://").removePrefix("http://").trimEnd('/')
            it[Keys.CDN_REGION] = cdnRegion
            it[Keys.APP_VERSION] = appVersion.trim().ifBlank { com.purecopy.reader.core.network.CopyMangaDefaults.DEFAULT_APP_VERSION }
            it[Keys.PROXY_MODE] = proxyMode.name
            it[Keys.PROXY_HOST] = proxyHost.trim()
            it[Keys.PROXY_PORT] = proxyPort.coerceIn(1, 65535)
            it[Keys.WEBVIEW_FALLBACK] = enableWebViewFallback
            it[Keys.ALLOW_INSECURE_TLS] = allowInsecureTls
            it[Keys.SMART_DOH] = enableSmartDoh
            it[Keys.AUTH_KEY] = optionalAuthKey.trim()
        }
    }

    suspend fun updateActiveApiHost(host: String) {
        val clean = host.trim().removePrefix("https://").removePrefix("http://").trimEnd('/')
        if (clean.isNotBlank()) {
            context.dataStore.edit { it[Keys.API_HOST] = clean }
        }
    }

    suspend fun updateMangaReader(
        mode: MangaReadMode,
        volumeKeyTurn: Boolean,
        keepScreenOn: Boolean,
        showStatusBar: Boolean,
        doublePage: Boolean = false,
    ) {
        context.dataStore.edit {
            it[Keys.MANGA_MODE] = mode.name
            it[Keys.MANGA_VOL_KEY] = volumeKeyTurn
            it[Keys.MANGA_SCREEN_ON] = keepScreenOn
            it[Keys.MANGA_STATUS_BAR] = showStatusBar
            it[Keys.MANGA_DOUBLE_PAGE] = doublePage
        }
    }

    suspend fun updateExportDefaultDir(useDefault: Boolean, treeUri: String) {
        context.dataStore.edit {
            it[Keys.EXPORT_USE_DEFAULT_DIR] = useDefault
            it[Keys.EXPORT_DEFAULT_DIR_URI] = treeUri
        }
    }

    suspend fun updateBackupEncrypt(enabled: Boolean) {
        context.dataStore.edit { it[Keys.BACKUP_ENCRYPT] = enabled }
    }

    private fun normalizeFontWeight(raw: Int): Int = when {
        raw <= 350 -> 300
        raw < 600 -> 500
        raw < 850 -> 800
        else -> 950
    }

    suspend fun updateNovelReader(
        pageMode: NovelPageMode,
        theme: NovelThemePreset,
        fontSizeSp: Float,
        lineHeight: Float,
        paragraphSpacingDp: Float,
        horizontalPaddingDp: Float,
        useSerifFont: Boolean,
        convertT2S: Boolean,
        customFontPath: String = "",
        volumeKeyTurn: Boolean = true,
        fontWeight: Int? = null,
    ) {
        context.dataStore.edit {
            it[Keys.NOVEL_PAGE_MODE] = pageMode.name
            it[Keys.NOVEL_THEME] = theme.name
            it[Keys.NOVEL_FONT_SIZE] = fontSizeSp.coerceIn(12f, 32f)
            it[Keys.NOVEL_LINE_HEIGHT] = lineHeight.coerceIn(1.2f, 2.4f)
            it[Keys.NOVEL_PARA_SPACING] = paragraphSpacingDp.coerceIn(4f, 32f)
            it[Keys.NOVEL_H_PADDING] = horizontalPaddingDp.coerceIn(8f, 40f)
            it[Keys.NOVEL_SERIF] = useSerifFont
            fontWeight?.let { w -> it[Keys.NOVEL_FONT_WEIGHT] = normalizeFontWeight(w) }
            it[Keys.T2S_NOVEL] = convertT2S
            it[Keys.NOVEL_CUSTOM_FONT] = customFontPath
            it[Keys.NOVEL_VOL_KEY] = volumeKeyTurn
        }
    }

    suspend fun updateLargeScreenMode(enabled: Boolean) {
        context.dataStore.edit { it[Keys.LARGE_SCREEN_MODE] = enabled }
    }

    suspend fun updateEinkMode(enabled: Boolean) {
        context.dataStore.edit { it[Keys.EINK_MODE] = enabled }
    }

    suspend fun updateDownloadParallelism(value: Int) {
        context.dataStore.edit { it[Keys.DOWNLOAD_PARALLELISM] = value.coerceIn(1, 16) }
    }

    suspend fun updateDetailCacheLimit(limit: Int) {
        context.dataStore.edit { it[Keys.DETAIL_CACHE_LIMIT] = limit.coerceIn(4, 40) }
    }

    suspend fun updateBookshelfSort(sort: String, onlyUpdate: Boolean, ascending: Boolean = false) {
        context.dataStore.edit {
            it[Keys.BOOKSHELF_SORT] = sort
            it[Keys.BOOKSHELF_ONLY_UPDATE] = onlyUpdate
            // 之前漏写了方向，导致「正序/逆序」一重启就回到默认
            it[Keys.BOOKSHELF_SORT_ASC] = ascending
        }
    }

    suspend fun saveAccount(token: String, username: String, nickname: String, avatar: String) {
        context.dataStore.edit {
            it[Keys.COPY_TOKEN] = token
            it[Keys.COPY_USERNAME] = username
            it[Keys.COPY_NICKNAME] = nickname
            it[Keys.COPY_AVATAR] = avatar
        }
    }

    suspend fun clearAccount() {
        context.dataStore.edit {
            it.remove(Keys.COPY_TOKEN)
            it.remove(Keys.COPY_USERNAME)
            it.remove(Keys.COPY_NICKNAME)
            it.remove(Keys.COPY_AVATAR)
        }
    }

    suspend fun updateWebDav(url: String, username: String, password: String, remoteDir: String) {
        context.dataStore.edit {
            it[Keys.WEBDAV_URL] = url.trim().trimEnd('/')
            it[Keys.WEBDAV_USER] = username.trim()
            it[Keys.WEBDAV_PASS] = password
            it[Keys.WEBDAV_DIR] = remoteDir.trim().ifBlank { "CopycopyModa" }
        }
    }

    suspend fun restoreReaderAndAppearance(
        themeMode: ThemeMode,
        dynamicColor: Boolean,
        t2sGlobal: Boolean,
        t2sNovel: Boolean,
        mangaReadMode: MangaReadMode,
        novelPageMode: NovelPageMode,
        novelTheme: NovelThemePreset,
        novelFontSizeSp: Float,
        novelLineHeight: Float,
        mangaVolumeKeyTurn: Boolean = true,
        mangaKeepScreenOn: Boolean = true,
        mangaShowStatusBar: Boolean = true,
        mangaDoublePage: Boolean = false,
        novelParagraphSpacingDp: Float = 12f,
        novelHorizontalPaddingDp: Float = 20f,
        novelUseSerifFont: Boolean = false,
        novelVolumeKeyTurn: Boolean = true,
        novelFontWeight: Int = 500,
    ) {
        context.dataStore.edit {
            it[Keys.THEME_MODE] = themeMode.name
            it[Keys.DYNAMIC_COLOR] = if (com.purecopy.reader.BuildConfig.EINK_VARIANT) false else dynamicColor
            it[Keys.T2S_GLOBAL] = t2sGlobal
            it[Keys.T2S_NOVEL] = t2sNovel
            it[Keys.MANGA_MODE] = mangaReadMode.name
            it[Keys.NOVEL_PAGE_MODE] = novelPageMode.name
            it[Keys.NOVEL_THEME] = novelTheme.name
            it[Keys.NOVEL_FONT_SIZE] = novelFontSizeSp
            it[Keys.NOVEL_LINE_HEIGHT] = novelLineHeight
            // 阅读器细节设置：均属应用内设置，随备份一并恢复
            it[Keys.MANGA_VOL_KEY] = mangaVolumeKeyTurn
            it[Keys.MANGA_SCREEN_ON] = mangaKeepScreenOn
            it[Keys.MANGA_STATUS_BAR] = mangaShowStatusBar
            it[Keys.MANGA_DOUBLE_PAGE] = mangaDoublePage
            it[Keys.NOVEL_PARA_SPACING] = novelParagraphSpacingDp
            it[Keys.NOVEL_H_PADDING] = novelHorizontalPaddingDp
            it[Keys.NOVEL_SERIF] = novelUseSerifFont
            it[Keys.NOVEL_FONT_WEIGHT] = normalizeFontWeight(novelFontWeight)
            it[Keys.NOVEL_VOL_KEY] = novelVolumeKeyTurn
        }
    }
}
