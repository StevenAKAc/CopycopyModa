package com.purecopy.reader.core.backup

import com.purecopy.reader.BuildConfig
import com.purecopy.reader.core.database.BookshelfDao
import com.purecopy.reader.core.database.BookshelfFolderDao
import com.purecopy.reader.core.database.BookshelfFolderEntity
import com.purecopy.reader.core.database.BookshelfEntity
import com.purecopy.reader.core.database.PureCopyDatabase
import com.purecopy.reader.core.database.ReadingSessionDao
import com.purecopy.reader.core.database.ReadingSessionEntity
import com.purecopy.reader.core.database.ReadingHistoryDao
import com.purecopy.reader.core.database.ReadingHistoryEntity
import com.purecopy.reader.core.datastore.AppPreferencesRepository
import com.purecopy.reader.core.datastore.AppSettings
import com.purecopy.reader.core.datastore.MangaReadMode
import com.purecopy.reader.core.datastore.NovelPageMode
import com.purecopy.reader.core.datastore.NovelThemePreset
import com.purecopy.reader.core.datastore.ThemeMode
import com.purecopy.reader.core.network.NetworkClientManager
import com.purecopy.reader.core.storage.TempStorageRules
import androidx.room.withTransaction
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
    // 漫画阅读器
    val mangaVolumeKeyTurn: Boolean = true,
    val mangaKeepScreenOn: Boolean = true,
    val mangaShowStatusBar: Boolean = true,
    val mangaDoublePage: Boolean = false,
    // 轻小说阅读器（自定义字体是外部文件路径，不纳入备份）
    val novelParagraphSpacingDp: Float = 12f,
    val novelHorizontalPaddingDp: Float = 20f,
    val novelUseSerifFont: Boolean = false,
    /** 正文字重：老备份没有这个字段，默认 400（常规） */
    val novelFontWeight: Int = 500,
    val novelVolumeKeyTurn: Boolean = true,
    // 书架排序（Fork 新增：顺序与「只看有更新」）
    val bookshelfSort: String = "TIME",
    val bookshelfSortAsc: Boolean = false,
    val bookshelfOnlyUpdate: Boolean = false,
)

data class RestoreSummary(
    val sessionsMerged: Int = 0,
    val sessionsUpdated: Int = 0,
    val bookshelfMerged: Int,
    val historyMerged: Int,
    val foldersMerged: Int = 0,
)

@Singleton
class BackupManager @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: android.content.Context,
    private val bookshelfDao: BookshelfDao,
    private val historyDao: ReadingHistoryDao,
    private val folderDao: BookshelfFolderDao,
    private val sessionDao: ReadingSessionDao,
    private val prefs: AppPreferencesRepository,
    private val clientManager: NetworkClientManager,
    private val database: PureCopyDatabase,
) {
    /** 解析旧备份（可能带缩进）与加密外层；宽容未知字段。 */
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** 新备份写出：紧凑 JSON + 唯一主键结构，尽量减小体积。 */
    private val encodeJson = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun exportJson(): String {
        val settings = prefs.current()
        val payload = PureCopyBackupPayload(
            schemaVersion = BackupSnapshotCodec.SCHEMA_V4,
            exportedAt = System.currentTimeMillis(),
            preferences = snapshotPreferences(settings),
            folders = folderDao.getAllWithDeleted(),
            works = BackupSnapshotCodec.buildWorks(
                shelf = bookshelfDao.getAllWithDeleted(),
                history = historyDao.getAllWithDeleted(),
                sessions = sessionDao.getAll(),
            ),
        )
        val raw = encodeJson.encodeToString(PureCopyBackupPayload.serializer(), payload)
        return if (settings.backupEncrypt) BackupCrypto.encrypt(raw) else raw
    }

    private fun snapshotPreferences(settings: AppSettings) = BackupPreferencesSnapshot(
        themeMode = settings.themeMode,
        dynamicColor = settings.dynamicColor,
        convertTraditionalToSimplified = settings.convertTraditionalToSimplified,
        novelConvertT2S = settings.novelConvertT2S,
        mangaReadMode = settings.mangaReadMode,
        novelPageMode = settings.novelPageMode,
        novelTheme = settings.novelTheme,
        novelFontSizeSp = settings.novelFontSizeSp,
        novelLineHeightMultiplier = settings.novelLineHeightMultiplier,
        mangaVolumeKeyTurn = settings.mangaVolumeKeyTurn,
        mangaKeepScreenOn = settings.mangaKeepScreenOn,
        mangaShowStatusBar = settings.mangaShowStatusBar,
        mangaDoublePage = settings.mangaDoublePage,
        novelParagraphSpacingDp = settings.novelParagraphSpacingDp,
        novelHorizontalPaddingDp = settings.novelHorizontalPaddingDp,
        novelUseSerifFont = settings.novelUseSerifFont,
        novelFontWeight = settings.novelFontWeight,
        novelVolumeKeyTurn = settings.novelVolumeKeyTurn,
        bookshelfSort = settings.bookshelfSort,
        bookshelfSortAsc = settings.bookshelfSortAsc,
        bookshelfOnlyUpdate = settings.bookshelfOnlyUpdate,
    )

    /** 导入/预演统一入口：自动识别加密外壳并解密，再解析 v4 或旧版平铺结构。 */
    private fun decodePayload(rawJson: String): PureCopyBackupPayload {
        val plain = BackupCrypto.decryptIfNeeded(rawJson)
        return json.decodeFromString(PureCopyBackupPayload.serializer(), plain)
    }

    /**
     * 合并预演：只算不写，返回报告供 UI 二次确认。
     * 与 [importJson] 共用同一套规则，避免「预演说一套、真做另一套」。
     */
    suspend fun previewMerge(rawJson: String): SnapshotMerger.Report = withContext(Dispatchers.IO) {
        val payload = decodePayload(rawJson)
        val snapshot = BackupSnapshotCodec.expand(payload)
        // 预演与真导入共用同一套「文件夹 + 书架」合并入口，统计口径一致
        val shelfResult = SnapshotMerger.mergeBookshelfState(
            localFolders = folderDao.getAllWithDeleted(),
            remoteFolders = payload.folders,
            localBooks = bookshelfDao.getAllWithDeleted(),
            remoteBooks = snapshot.shelf,
        )
        val (_, historyReport) = SnapshotMerger.mergeHistory(historyDao.getAllWithDeleted(), snapshot.history)
        val (_, sessionReport) = SnapshotMerger.mergeSessions(sessionDao.getAll(), snapshot.sessions)
        shelfResult.report.copy(
            historyAdded = historyReport.historyAdded,
            historyUpdated = historyReport.historyUpdated,
            sessionsAdded = sessionReport.sessionsAdded,
            sessionsDeduped = sessionReport.sessionsDeduped,
            sessionsDropped = sessionReport.sessionsDropped,
            totalDurationBefore = sessionReport.totalDurationBefore,
            totalDurationAfter = sessionReport.totalDurationAfter,
        )
    }

    /**
     * 把当前状态写进 filesDir/pre-merge-<ts>.json，只留最近 7 份。
     * 先写 .tmp 再改名，进程中途被杀不会留下半截 json；.tmp 由 finally 与启动清扫兜底。
     */
    private suspend fun writePreMergeSnapshot() {
        val dir = java.io.File(appContext.filesDir, "pre-merge").apply { mkdirs() }
        val now = System.currentTimeMillis()
        val file = java.io.File(dir, "pre-merge-$now.json")
        val tmp = java.io.File(dir, "pre-merge-$now.json.tmp")
        try {
            val text = exportJson()
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                file.writeText(text)
            }
        } finally {
            if (tmp.exists()) runCatching { tmp.delete() }
        }
        TempStorageRules.prunePreMergeSnapshots(dir)
    }

    suspend fun importJson(rawJson: String): RestoreSummary {
        val payload = decodePayload(rawJson)
        val snapshot = BackupSnapshotCodec.expand(payload)

        // 合并前先留一份当前状态，误合并可以手工回滚
        runCatching { writePreMergeSnapshot() }

        // 文件夹与书架一次性合并：云端文件夹名/归属为基准，本地与云端新增取并集，
        // 无法解析归属的书归入未分组；文件夹旧 id 与书籍 folderId 在同一入口完成重映射。
        val localFoldersBefore = folderDao.getAllWithDeleted()
        val localBooksBefore = bookshelfDao.getAllWithDeleted()
        val shelfResult = SnapshotMerger.mergeBookshelfState(
            localFolders = localFoldersBefore,
            remoteFolders = payload.folders,
            localBooks = localBooksBefore,
            remoteBooks = snapshot.shelf,
        )
        val mergedFolders = shelfResult.folders
        val mergedShelf = shelfResult.books
        val mergedFolderIds = mergedFolders.mapTo(HashSet()) { it.id }
        val obsoleteFolderIds = localFoldersBefore.map { it.id }.filter { it !in mergedFolderIds }
        val mergedHistory = SnapshotMerger.mergeHistory(historyDao.getAllWithDeleted(), snapshot.history).first

        // 关键修复：会话合并后
        // - 本地已有 sid 保留本地自增 id（远端更完整时按该 id 覆盖更新）；
        // - 远端新增 sid 的 id 已被归一为 0，由本地数据库重新分配自增 id，绝不复用旧设备 id；
        // 旧逻辑用「id 是否在本地已存在」过滤新增列表，会把与本地 id 撞号的远端会话整批丢掉。
        val localSessions = sessionDao.getAll()
        val localById = localSessions.associateBy { it.id }
        val (mergedSessions, sessionReport) = SnapshotMerger.mergeSessions(localSessions, snapshot.sessions)
        val existingToUpdate = mergedSessions.filter { it.id != 0L }
        val newSessions = mergedSessions.filter { it.id == 0L }
        val updatedCount = existingToUpdate.count { merged -> localById[merged.id] != merged }
        // 一次事务落库：任一步失败整体回滚，不留下「书/历史已导入但会话缺失」的半恢复状态
        database.withTransaction {
            if (obsoleteFolderIds.isNotEmpty()) folderDao.deleteByIds(obsoleteFolderIds)
            mergedFolders.forEach { folderDao.upsert(it) }
            if (existingToUpdate.isNotEmpty()) sessionDao.upsertAll(existingToUpdate)
            if (newSessions.isNotEmpty()) sessionDao.insertAll(newSessions)
            bookshelfDao.upsertAll(mergedShelf)
            historyDao.upsertAll(mergedHistory)
        }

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
            mangaVolumeKeyTurn = p.mangaVolumeKeyTurn,
            mangaKeepScreenOn = p.mangaKeepScreenOn,
            mangaShowStatusBar = p.mangaShowStatusBar,
            mangaDoublePage = p.mangaDoublePage,
            novelParagraphSpacingDp = p.novelParagraphSpacingDp,
            novelHorizontalPaddingDp = p.novelHorizontalPaddingDp,
            novelUseSerifFont = p.novelUseSerifFont,
            novelFontWeight = p.novelFontWeight,
            novelVolumeKeyTurn = p.novelVolumeKeyTurn,
        )
        // 书架排序是 Fork 新增的偏好，旧备份里没有，失败也不该影响整体恢复
        runCatching {
            prefs.updateBookshelfSort(p.bookshelfSort, p.bookshelfOnlyUpdate, p.bookshelfSortAsc)
        }

        return RestoreSummary(
            sessionsMerged = newSessions.size,
            sessionsUpdated = updatedCount,
            bookshelfMerged = snapshot.shelf.size,
            historyMerged = snapshot.history.size,
            foldersMerged = payload.folders.size,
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

    suspend fun restoreFromWebDav(): RestoreSummary = importJson(fetchWebDavJson())

    /** 只把云端备份拉下来（不写库），供「预演 → 确认」流程使用。 */
    suspend fun fetchWebDavJson(): String = withContext(Dispatchers.IO) {
        val cfg = prefs.current()
        val (dirUrl, fileUrl, auth) = resolveWebDavTargets(cfg.webDavUrl, cfg.webDavRemoteDir, cfg.webDavUsername, cfg.webDavPassword)
        val client = clientManager.buildPlainClient(useProxy = true)

        val raw = run {
            // 旧版本远端目录默认叫 PureCopy，升级后仍要能找到当时的备份
            val legacyDirUrl = dirUrl
                .replace("/CopycopyModa", "/PureCopy")
                .replace("/copycopymoda", "/PureCopy")
            // 依次尝试：新命名 → 旧目录 → 旧 Fork 命名（带 _moda）→ 上游命名
            val candidates = buildList {
                add(fileUrl)
                if (legacyDirUrl != dirUrl) {
                    add("${legacyDirUrl}${BACKUP_FILE_PREFIX}${BuildConfig.BACKUP_SUFFIX}.json")
                }
                add("${dirUrl}${BACKUP_FILE_PREFIX}${BuildConfig.BUILD_TAG}.json")
                add("${dirUrl}${LEGACY_BACKUP_FILE_PREFIX}${BuildConfig.BUILD_TAG}.json")
            }.distinct()
            var lastError: IOException? = null
            for (url in candidates) {
                val body = client.newCall(
                    Request.Builder().url(url).get().header("Authorization", auth).build()
                ).execute().use { resp ->
                    if (resp.isSuccessful) {
                        resp.body?.string().orEmpty()
                    } else {
                        lastError = IOException("WebDAV 下载备份失败 (HTTP ${resp.code})")
                        null
                    }
                }
                if (!body.isNullOrBlank()) return@run body
            }
            throw lastError ?: IOException("WebDAV 下载备份失败（未找到备份文件）")
        }
        if (raw.isBlank()) throw IOException("WebDAV 备份文件为空")
        raw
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
        // 按构建变体区分文件名：官方版与调试/墨水屏包共享同一云目录时互不覆盖
        // one WebDAV account without overwriting each other's backup.
        val fileUrl = "${dirUrl}${BACKUP_FILE_PREFIX}${BuildConfig.BACKUP_SUFFIX}.json"
        val auth = Credentials.basic(user, pass)
        return Triple(dirUrl, fileUrl, auth)
    }

    companion object {

        /** 新项目名的备份文件前缀；旧版为 purecopy_backup，读取时做兼容回退。 */
        private const val BACKUP_FILE_PREFIX = "copycopymoda_backup"
        private const val LEGACY_BACKUP_FILE_PREFIX = "purecopy_backup"

        /**
         * 本地导出时 SAF 弹窗的默认文件名。
         * 必须与 WebDAV 上传的文件名同源，否则「导出」和「云同步」会产出两套命名。
         */
        fun defaultJsonFileName(): String = "$BACKUP_FILE_PREFIX${BuildConfig.BACKUP_SUFFIX}.json"

        /**
         * 恢复/迁移数据时兜底：folderId 指向不存在的文件夹，说明这条归属已失效，
         * 直接归位到书架根目录，避免出现「在全部里看得到、进哪个文件夹都找不到」的孤儿书。
         */
        fun normalizeFolderIds(
            items: List<BookshelfEntity>,
            validFolderIds: Set<String>,
        ): List<BookshelfEntity> = items.map { item ->
            if (item.folderId.isBlank() || item.folderId in validFolderIds) item
            else item.copy(folderId = "")
        }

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

        /**
         * 会话按「类型 + 作品 + 开始时间」去重：
         * 重复恢复同一份备份不会把阅读时长翻倍。
         */
        fun mergeSessions(
            local: List<ReadingSessionEntity>,
            incoming: List<ReadingSessionEntity>,
        ): List<ReadingSessionEntity> {
            val seen = local.mapTo(HashSet()) { "${it.contentType}|${it.pathWord}|${it.startedAt}" }
            return incoming.filter { seen.add("${it.contentType}|${it.pathWord}|${it.startedAt}") }
        }
    }
}
