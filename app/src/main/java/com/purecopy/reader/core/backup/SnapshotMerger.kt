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
     * 文件夹合并（v1.6.6 起支持改名同步与跨设备身份收敛）。
     *
     * 旧实现只按「类型 + 名称」匹配：一端改名后名称不再相同，就会被当成新文件夹，
     * 结果出现两个文件夹（旧名 + 新名）且书被拆到两边。现在按以下优先级认同一文件夹：
     *   1) 本地 id 相同；
     *   2) 稳定身份 uid / 历史别名 uidAliases 有交集（改名后仍能认出同一个，兼容只部分同步过的设备）；
     *   3) 同类型同名（兼容旧设备/旧备份；远端墓碑可匹配本地同名活动夹以传播删除）。
     *
     * 名称 / 顺序按 `updatedAt` 新者为准（时间相同取字典序较小名，保证两端对称收敛）；
     * 两端身份不一致时取最小 uid 作规范 uid，其余旧 uid 记入 uidAliases 并随备份带出，
     * 这样对方设备哪怕还拿着旧 uid，下次改名同步仍能认回同一个文件夹。
     * 返回合并后的文件夹（唯一 id）+ 远端 id → 本地 id 的映射（供书架重写 folderId）。
     */
    fun mergeFolders(
        local: List<com.purecopy.reader.core.database.BookshelfFolderEntity>,
        remote: List<com.purecopy.reader.core.database.BookshelfFolderEntity>,
    ): Pair<List<com.purecopy.reader.core.database.BookshelfFolderEntity>, Pair<Map<String, String>, Report>> {
        val merged = ArrayList<com.purecopy.reader.core.database.BookshelfFolderEntity>()
        local.forEach { folder -> merged += normalizeFolder(folder) }
        val remap = HashMap<String, String>()
        var added = 0
        var matched = 0

        remote.forEach { raw ->
            val rawIds = identityIds(raw)
            var index = merged.indexOfFirst { it.id == raw.id }
            if (index < 0) {
                index = merged.indexOfFirst { existing -> identityIds(existing).any { it in rawIds } }
            }
            if (index < 0) {
                index = merged.indexOfFirst { existing ->
                    existing.contentType == raw.contentType &&
                        existing.name.trim() == raw.name.trim() &&
                        (raw.deletedAt > 0L || existing.deletedAt == 0L)
                }
            }
            if (index < 0) {
                // 新文件夹：尽量沿用远端 id；本地恰好有同 id 的不同文件夹时换一个，避免主键互相覆盖
                val newId = if (merged.none { it.id == raw.id }) {
                    raw.id
                } else {
                    "folder_${System.currentTimeMillis()}_${(1000..9999).random()}"
                }
                val created = normalizeFolder(raw).copy(id = newId, updatedAt = effectiveFolderTime(raw))
                merged += created
                remap[raw.id] = newId
                if (created.deletedAt == 0L) added++
            } else {
                val existing = merged[index]
                remap[raw.id] = existing.id
                val localTime = effectiveFolderTime(existing)
                val remoteTime = effectiveFolderTime(raw)
                val remoteWins = remoteTime > localTime ||
                    (remoteTime == localTime && raw.name < existing.name)
                val localIds = identityIds(existing)
                val common = localIds intersect rawIds
                val identities = (localIds + rawIds).filter { it.isNotBlank() }.toSortedSet()
                // 两端已有共同身份（通常是同一 uid）就沿用；否则取确定性最小者收敛
                val canonicalUid = common.minOrNull() ?: identities.firstOrNull() ?: existing.id
                val aliases = identities.filter { it != canonicalUid }.joinToString(",")
                merged[index] = existing.copy(
                    name = if (remoteWins) raw.name else existing.name,
                    sortOrder = if (remoteWins) raw.sortOrder else existing.sortOrder,
                    uid = canonicalUid,
                    uidAliases = aliases,
                    // 至少等于 createdAt：避免旧备份 updatedAt=0 把时间戳拉回去
                    updatedAt = maxOf(localTime, remoteTime, existing.createdAt),
                    // 任一端删除都保留墓碑：删掉的文件夹不会因另一端的旧备份复活
                    deletedAt = maxOf(existing.deletedAt, raw.deletedAt),
                )
                matched++
            }
        }
        return merged to (remap to Report(foldersAdded = added, foldersMerged = matched))
    }

    /** 一个文件夹的全部已知身份：规范 uid + 历史别名 + 本地 id（旧数据 id 即 uid）。 */
    private fun identityIds(folder: com.purecopy.reader.core.database.BookshelfFolderEntity): Set<String> {
        val ids = LinkedHashSet<String>()
        ids += folder.uid.ifBlank { folder.id }
        if (folder.id.isNotBlank()) ids += folder.id
        folder.uidAliases.split(',').map { it.trim() }.filter { it.isNotBlank() }.forEach { ids += it }
        return ids
    }

    /** 读取旧数据/旧备份时补齐 uid 与别名（把本地 id 记成别名，后续改 uid 也不丢旧身份）。 */
    private fun normalizeFolder(
        folder: com.purecopy.reader.core.database.BookshelfFolderEntity,
    ): com.purecopy.reader.core.database.BookshelfFolderEntity {
        val uid = folder.uid.ifBlank { folder.id }
        val aliases = identityIds(folder).filter { it != uid }.sorted().joinToString(",")
        if (uid == folder.uid && aliases == folder.uidAliases) return folder
        return folder.copy(uid = uid, uidAliases = aliases)
    }

    private fun effectiveFolderTime(folder: com.purecopy.reader.core.database.BookshelfFolderEntity): Long =
        maxOf(folder.updatedAt, folder.createdAt, folder.deletedAt)

    private fun sha1(raw: String): String {
        val bytes = MessageDigest.getInstance("SHA-1").digest(raw.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
