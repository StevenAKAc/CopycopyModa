package com.purecopy.reader.core.backup

import com.purecopy.reader.core.database.BookshelfDao
import com.purecopy.reader.core.database.BookshelfEntity
import com.purecopy.reader.core.database.ReadingHistoryDao
import com.purecopy.reader.core.database.ReadingHistoryEntity
import com.purecopy.reader.core.datastore.AppPreferencesRepository
import com.purecopy.reader.core.datastore.MangaReadMode
import com.purecopy.reader.core.datastore.NovelPageMode
import com.purecopy.reader.core.datastore.NovelThemePreset
import com.purecopy.reader.core.datastore.ThemeMode
import com.purecopy.reader.core.network.NetworkClientManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class BackupPreferencesSnapshot(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val convertTraditionalToSimplified: Boolean = true,
    val novelConvertT2S: Boolean = true,
    val mangaReadMode: MangaReadMode = MangaReadMode.WEBTOON,
    val novelPageMode: NovelPageMode = NovelPageMode.SLIDE,
    val novelTheme: NovelThemePreset = NovelThemePreset.PARCHMENT,
    val novelFontSizeSp: Float = 18f,
    val novelLineHeightMultiplier: Float = 1.65f,
)

@Serializable
data class PureCopyBackupPayload(
    val schemaVersion: Int = 1,
    val exportedAt: Long = System.currentTimeMillis(),
    val bookshelf: List<BookshelfEntity> = emptyList(),
    val history: List<ReadingHistoryEntity> = emptyList(),
    val preferences: BackupPreferencesSnapshot = BackupPreferencesSnapshot(),
)

data class RestoreSummary(
    val bookshelfMerged: Int,
    val historyMerged: Int,
)

@Singleton
class BackupManager @Inject constructor(
    private val bookshelfDao: BookshelfDao,
    private val historyDao: ReadingHistoryDao,
    private val prefs: AppPreferencesRepository,
    private val clientManager: NetworkClientManager,
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun exportJson(): String {
        val settings = prefs.current()
        val payload = PureCopyBackupPayload(
            schemaVersion = 1,
            exportedAt = System.currentTimeMillis(),
            bookshelf = bookshelfDao.getAll(),
            history = historyDao.getAll(),
            preferences = BackupPreferencesSnapshot(
                themeMode = settings.themeMode,
                dynamicColor = settings.dynamicColor,
                convertTraditionalToSimplified = settings.convertTraditionalToSimplified,
                novelConvertT2S = settings.novelConvertT2S,
                mangaReadMode = settings.mangaReadMode,
                novelPageMode = settings.novelPageMode,
                novelTheme = settings.novelTheme,
                novelFontSizeSp = settings.novelFontSizeSp,
                novelLineHeightMultiplier = settings.novelLineHeightMultiplier,
            ),
        )
        return json.encodeToString(payload)
    }

    suspend fun importJson(rawJson: String): RestoreSummary {
        val payload = json.decodeFromString<PureCopyBackupPayload>(rawJson)
        val mergedShelf = mergeBookshelf(bookshelfDao.getAll(), payload.bookshelf)
        val mergedHistory = mergeHistory(historyDao.getAll(), payload.history)

        bookshelfDao.upsertAll(mergedShelf)
        historyDao.upsertAll(mergedHistory)

        val p = payload.preferences
        prefs.restoreReaderAndAppearance(
            themeMode = p.themeMode,
            dynamicColor = p.dynamicColor,
            t2sGlobal = p.convertTraditionalToSimplified,
            t2sNovel = p.novelConvertT2S,
            mangaReadMode = p.mangaReadMode,
            novelPageMode = p.novelPageMode,
            novelTheme = p.novelTheme,
            novelFontSizeSp = p.novelFontSizeSp,
            novelLineHeight = p.novelLineHeightMultiplier,
        )
        return RestoreSummary(
            bookshelfMerged = payload.bookshelf.size,
            historyMerged = payload.history.size,
        )
    }

    suspend fun uploadToWebDav(): String = withContext(Dispatchers.IO) {
        val cfg = prefs.current()
        val (dirUrl, fileUrl, auth) = resolveWebDavTargets(cfg.webDavUrl, cfg.webDavRemoteDir, cfg.webDavUsername, cfg.webDavPassword)
        val client = clientManager.buildPlainClient(useProxy = true)

        // Ensure remote directory exists (MKCOL returns 201 or 405 if already exists)
        val mkcol = Request.Builder()
            .url(dirUrl)
            .method("MKCOL", ByteArray(0).toRequestBody(null))
            .header("Authorization", auth)
            .build()
        runCatching { client.newCall(mkcol).execute().close() }

        val content = exportJson()
        val putReq = Request.Builder()
            .url(fileUrl)
            .put(content.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Authorization", auth)
            .build()

        client.newCall(putReq).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("WebDAV 上传失败 (HTTP ${resp.code} ${resp.message})")
            }
        }
        fileUrl
    }

    suspend fun restoreFromWebDav(): RestoreSummary = withContext(Dispatchers.IO) {
        val cfg = prefs.current()
        val (_, fileUrl, auth) = resolveWebDavTargets(cfg.webDavUrl, cfg.webDavRemoteDir, cfg.webDavUsername, cfg.webDavPassword)
        val client = clientManager.buildPlainClient(useProxy = true)

        val getReq = Request.Builder()
            .url(fileUrl)
            .get()
            .header("Authorization", auth)
            .build()

        val raw = client.newCall(getReq).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("WebDAV 下载备份失败 (HTTP ${resp.code})")
            }
            resp.body?.string().orEmpty()
        }
        if (raw.isBlank()) throw IOException("WebDAV 备份文件为空")
        importJson(raw)
    }

    suspend fun testWebDavConnection(): Int = withContext(Dispatchers.IO) {
        val cfg = prefs.current()
        val (dirUrl, _, auth) = resolveWebDavTargets(cfg.webDavUrl, cfg.webDavRemoteDir, cfg.webDavUsername, cfg.webDavPassword)
        val client = clientManager.buildPlainClient(useProxy = true)
        val req = Request.Builder()
            .url(cfg.webDavUrl.trim().trimEnd('/') + "/")
            .method("PROPFIND", ByteArray(0).toRequestBody(null))
            .header("Depth", "0")
            .header("Authorization", auth)
            .build()
        client.newCall(req).execute().use { resp ->
            if (resp.code in 200..299 || resp.code == 207) {
                resp.code
            } else {
                throw IOException("WebDAV 连通校验失败 (HTTP ${resp.code}, target=$dirUrl)")
            }
        }
    }

    private fun resolveWebDavTargets(
        baseUrl: String,
        remoteDir: String,
        user: String,
        pass: String,
    ): Triple<String, String, String> {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (!cleanBase.startsWith("http://") && !cleanBase.startsWith("https://")) {
            throw IllegalArgumentException("请输入合法的 WebDAV 服务器地址（以 http:// 或 https:// 开头）")
        }
        val cleanDir = remoteDir.trim().trim('/')
        val dirUrl = if (cleanDir.isEmpty()) "$cleanBase/" else "$cleanBase/$cleanDir/"
        val fileUrl = "${dirUrl}purecopy_backup.json"
        val auth = Credentials.basic(user, pass)
        return Triple(dirUrl, fileUrl, auth)
    }

    companion object {
        fun mergeBookshelf(
            local: List<BookshelfEntity>,
            incoming: List<BookshelfEntity>,
        ): List<BookshelfEntity> {
            val map = LinkedHashMap<String, BookshelfEntity>()
            local.forEach { map["${it.sourceId}:${it.contentType}:${it.pathWord}"] = it }
            incoming.forEach { item ->
                val key = "${item.sourceId}:${item.contentType}:${item.pathWord}"
                val cur = map[key]
                map[key] = if (cur == null || item.updatedAt >= cur.updatedAt) item else cur
            }
            return map.values.toList()
        }

        fun mergeHistory(
            local: List<ReadingHistoryEntity>,
            incoming: List<ReadingHistoryEntity>,
        ): List<ReadingHistoryEntity> {
            val map = LinkedHashMap<String, ReadingHistoryEntity>()
            local.forEach { map["${it.sourceId}:${it.contentType}:${it.pathWord}"] = it }
            incoming.forEach { item ->
                val key = "${item.sourceId}:${item.contentType}:${item.pathWord}"
                val cur = map[key]
                map[key] = if (cur == null || item.readAt >= cur.readAt) item else cur
            }
            return map.values.toList()
        }
    }
}
