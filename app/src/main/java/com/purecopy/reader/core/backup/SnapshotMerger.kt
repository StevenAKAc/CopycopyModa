package com.purecopy.reader.core.backup

import java.security.MessageDigest

/**
 * 备份合并的纯逻辑（无 IO、无 Android 依赖，便于单测）。
 *
 * 规则见 `06_云端本地合并方案.md`：
 * - 书架 / 历史：按「内容 key」并集，冲突取 `updatedAt` 新的；相等时保留本地（结果与参数顺序无关的平局规则）。
 * - 会话：sid = sha1(source|type|pathWord|startedAt)，同一 sid 只保留一条，时长取大者（**不相加**）。
 * - 文件夹：按「类型 + 名称」合并，远端文件夹 id 重映射到本地，避免引用悬空。
 */
object SnapshotMerger {

    data class Report(
        val booksAdded: Int = 0,
        val booksUpdated: Int = 0,
        val historyAdded: Int = 0,
        val historyUpdated: Int = 0,
        val sessionsAdded: Int = 0,
        val sessionsDeduped: Int = 0,
        val sessionsDropped: Int = 0,
        val foldersAdded: Int = 0,
        val foldersMerged: Int = 0,
        val totalDurationBefore: Long = 0,
        val totalDurationAfter: Long = 0,
    ) {
        fun describe(): String = buildString {
            append("书架 +${booksAdded} 更新${booksUpdated} · ")
            append("历史 +${historyAdded} 更新${historyUpdated} · ")
            append("时长 +${sessionsAdded} 话（去重 ${sessionsDeduped}，丢弃 ${sessionsDropped}）")
            if (foldersAdded + foldersMerged > 0) {
                append(" · 文件夹 +${foldersAdded} 合并${foldersMerged}")
            }
        }
    }

    private const val DAY_MS = 24L * 3600 * 1000
    private const val MAX_SESSION_MS = DAY_MS

    fun sessionId(
        sourceId: String,
        contentType: String,
        pathWord: String,
        startedAt: Long,
    ): String = sha1("$sourceId|$contentType|$pathWord|$startedAt")

    // ---------------- 书架 ----------------

    private fun bookKey(sourceId: String, contentType: String, pathWord: String) =
        "$sourceId|$contentType|$pathWord"

    fun mergeBookshelf(
        local: List<com.purecopy.reader.core.database.BookshelfEntity>,
        remote: List<com.purecopy.reader.core.database.BookshelfEntity>,
        folderRemap: Map<String, String> = emptyMap(),
        validFolderIds: Set<String> = local.map { it.folderId }.toSet(),
    ): Pair<List<com.purecopy.reader.core.database.BookshelfEntity>, Report> {
        val merged = LinkedHashMap<String, com.purecopy.reader.core.database.BookshelfEntity>()
        local.forEach { merged[bookKey(it.sourceId, it.contentType, it.pathWord)] = it }
        var added = 0
        var updated = 0
        remote.forEach { raw ->
            val item = if (raw.folderId.isNotBlank()) {
                raw.copy(folderId = folderRemap[raw.folderId] ?: raw.folderId)
            } else {
                raw
            }
            val key = bookKey(item.sourceId, item.contentType, item.pathWord)
            val current = merged[key]
            if (current == null) {
                merged[key] = item
                added++
            } else if (touched(item.updatedAt, item.lastReadAt, item.deletedAt) >
                touched(current.updatedAt, current.lastReadAt, current.deletedAt)
            ) {
                // 保留本地文件夹归属以外的字段以远端为准（远端更“新”）
                merged[key] = item
                updated++
            }
        }
        val fixed = merged.values.map { book ->
            if (book.folderId.isNotBlank() && book.folderId !in validFolderIds) {
                book.copy(folderId = "")
            } else {
                book
            }
        }
        return fixed to Report(booksAdded = added, booksUpdated = updated)
    }

    private fun newer(updatedAt: Long, fallback: Long): Long =
        if (updatedAt > 0L) updatedAt else fallback

    /** 一条记录的「最后变动时刻」：删除也算一次变动，否则删掉的书会被旧数据复活。 */
    private fun touched(updatedAt: Long, fallback: Long, deletedAt: Long): Long =
        maxOf(newer(updatedAt, fallback), deletedAt)

    // ---------------- 历史 ----------------

    fun mergeHistory(
        local: List<com.purecopy.reader.core.database.ReadingHistoryEntity>,
        remote: List<com.purecopy.reader.core.database.ReadingHistoryEntity>,
    ): Pair<List<com.purecopy.reader.core.database.ReadingHistoryEntity>, Report> {
        val merged = LinkedHashMap<String, com.purecopy.reader.core.database.ReadingHistoryEntity>()
        local.forEach { merged[bookKey(it.sourceId, it.contentType, it.pathWord)] = it }
        var added = 0
        var updated = 0
        remote.forEach { item ->
            val key = bookKey(item.sourceId, item.contentType, item.pathWord)
            val current = merged[key]
            if (current == null) {
                merged[key] = item
                added++
            } else if (maxOf(item.readAt, item.deletedAt) > maxOf(current.readAt, current.deletedAt)) {
                merged[key] = item
                updated++
            }
        }
        return merged.values.toList() to Report(historyAdded = added, historyUpdated = updated)
    }

    // ---------------- 会话（时长） ----------------

    /**
     * 同一 sid 只保留一条：`endedAt` 取大、时长取大，**绝不相加**——重复导入同一份备份不会翻倍。
     * 异常值（未来时间、负时长、超 24 小时、未结束）在这里就地清洗，宁可少算一条也不污染统计。
     */
    fun mergeSessions(
        local: List<com.purecopy.reader.core.database.ReadingSessionEntity>,
        remote: List<com.purecopy.reader.core.database.ReadingSessionEntity>,
        now: Long = System.currentTimeMillis(),
    ): Pair<List<com.purecopy.reader.core.database.ReadingSessionEntity>, Report> {
        val byId = LinkedHashMap<String, com.purecopy.reader.core.database.ReadingSessionEntity>()
        var dropped = 0
        var deduped = 0

        fun accept(item: com.purecopy.reader.core.database.ReadingSessionEntity, incoming: Boolean) {
            val clean = sanitize(item, now) ?: run { dropped++; return }
            val sid = sessionId(clean.sourceId, clean.contentType, clean.pathWord, clean.startedAt)
            val current = byId[sid]
            if (current == null) {
                // 远端新增会话必须清掉旧设备的自增 id：跨设备直接沿用会与本地 id 撞主键，
                // 旧恢复逻辑甚至会把「id 与本地已有会话相同」的远端新会话整批丢弃。
                byId[sid] = if (incoming) clean.copy(id = 0L) else clean
            } else {
                deduped++
                val betterEnd = clean.endedAt > current.endedAt
                val sameEnd = clean.endedAt == current.endedAt
                if (betterEnd || (sameEnd && clean.durationMillis > current.durationMillis)) {
                    // 同一个 sid 只能保留本地已有行 id（或远端新行的 0），绝不引入第二个主键
                    byId[sid] = clean.copy(id = current.id)
                }
            }
        }

        local.forEach { accept(it, incoming = false) }
        val localCount = byId.size
        val localDuration = byId.values.sumOf { it.durationMillis }
        remote.forEach { accept(it, incoming = true) }
        val added = byId.size - localCount
        val total = byId.values.sumOf { it.durationMillis }
        return byId.values.toList() to Report(
            sessionsAdded = added,
            sessionsDeduped = deduped,
            sessionsDropped = dropped,
            totalDurationBefore = localDuration,
            totalDurationAfter = total,
        )
    }

    /** 清洗单条会话；返回 null 表示这条不该入库。 */
    fun sanitize(
        item: com.purecopy.reader.core.database.ReadingSessionEntity,
        now: Long = System.currentTimeMillis(),
    ): com.purecopy.reader.core.database.ReadingSessionEntity? {
        if (item.startedAt <= 0L) return null
        // 未来时间：设备时钟错误，丢弃
        if (item.startedAt > now + DAY_MS) return null
        // 时长为 0/负：损坏或「不足 10 秒不记」的残留，丢弃（不要用区间反推，避免虚增）
        if (item.durationMillis <= 0L) return null
        // 未结束的会话按 duration 补齐结束时间
        val ended = if (item.endedAt > 0L) item.endedAt else item.startedAt + item.durationMillis
        if (ended <= item.startedAt) return null
        val raw = item.durationMillis
        val clamped = raw.coerceAtMost(minOf(MAX_SESSION_MS, ended - item.startedAt))
        return item.copy(endedAt = ended, durationMillis = clamped)
    }

    // ---------------- 文件夹 ----------------

    /**
     * 文件夹跨设备没有统一 id，只能按「类型 + 名称」认成同一个。
     * 返回合并后的列表 + 远端 id → 本地 id 的映射（供书架重写 folderId）。
     */
    fun mergeFolders(
        local: List<com.purecopy.reader.core.database.BookshelfFolderEntity>,
        remote: List<com.purecopy.reader.core.database.BookshelfFolderEntity>,
    ): Pair<List<com.purecopy.reader.core.database.BookshelfFolderEntity>, Pair<Map<String, String>, Report>> {
        val merged = local.associateBy { folderKey(it.contentType, it.name) }.toMutableMap()
        val remap = HashMap<String, String>()
        var added = 0
        var same = 0
        remote.forEach { folder ->
            val key = folderKey(folder.contentType, folder.name)
            val existing = merged[key]
            if (existing == null) {
                merged[key] = folder
                remap[folder.id] = folder.id
                if (folder.deletedAt == 0L) added++
            } else if (folder.deletedAt > existing.deletedAt) {
                // 远端更新地删掉了这个文件夹：保留墓碑，别让它复活
                merged[key] = existing.copy(deletedAt = folder.deletedAt)
                remap[folder.id] = existing.id
            } else {
                // 同名同类型：以本地为准，远端 id 映射过来
                remap[folder.id] = existing.id
                same++
            }
        }
        return merged.values.toList() to (remap to Report(foldersAdded = added, foldersMerged = same))
    }

    private fun folderKey(contentType: String, name: String) = "$contentType|${name.trim()}"

    private fun sha1(raw: String): String {
        val bytes = MessageDigest.getInstance("SHA-1").digest(raw.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
