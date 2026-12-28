package com.purecopy.reader.core.backup

import com.purecopy.reader.core.database.BookshelfEntity
import com.purecopy.reader.core.database.BookshelfFolderEntity
import com.purecopy.reader.core.text.ChineseConverter
import java.security.MessageDigest

/**
 * 备份合并的纯逻辑（无 IO、无 Android 依赖，便于单测）。
 *
 * 规则见 `06_云端本地合并方案.md`：
 * - 历史 / 会话：保持原有规则不变（历史按 readAt 取新；会话按 sid 去重取长，绝不相加）。
 * - 文件夹与书架（v1.6.7 起以云端为基准）：
 *   1) 文件夹身份按「同类型 id → uid/别名交集 → 同类型同名（仅双方均未删除）」合并，旧重复夹先归并；
 *      双方共有的活动文件夹名称/排序以云端为准，任一端删除的墓碑保留，远端 id 重映射到本地。
 *   2) 共有且在架的书：以云端文件夹归属为基准全覆盖（不再被本地较新的阅读进度时间挡住）；
 *      其余字段沿用较新时间者（本地更新的进度不会被旧云备份拉回）。
 *   3) 仅本地新增 / 仅云端新增的书：并集保留；所在文件夹能解析到合并后的有效活动文件夹则保留，
 *      解析不到（文件夹已删 / 悬空 / 类型不符 / 冲突）一律归入未分组（folderId=""），绝不丢书。
 *   4) 书架删除/复活仍按墓碑时间取新；标题顺带修复旧词库写入的简体错字。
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

    /** 书架同步合并的完整结果：文件夹、书籍与统计。 */
    data class ShelfMergeResult(
        val folders: List<BookshelfFolderEntity>,
        val books: List<BookshelfEntity>,
        val report: Report,
    )

    /** 文件夹合并明细：本地/远端旧 id 都映射到合并后的规范 id（供书籍归属重写）。 */
    data class FolderMergeResult(
        val folders: List<BookshelfFolderEntity>,
        val localRemap: Map<String, String>,
        val remoteRemap: Map<String, String>,
        val report: Report,
    )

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

    /**
     * 书架条目合并（v1.6.7 书架同步规则）。
     *
     * @param folderRemap 云端文件夹 id → 合并后规范文件夹 id
     * @param validFolderIds 合并后仍然有效的活动文件夹 id（已删除/墓碑不在内）
     * @param localFolderRemap 本地旧文件夹 id → 合并后规范文件夹 id（含本地重复夹归并）
     * @param folderTypeById 文件夹 id → 所属内容类型；书只能归属同类型文件夹
     */
    fun mergeBookshelf(
        local: List<BookshelfEntity>,
        remote: List<BookshelfEntity>,
        folderRemap: Map<String, String> = emptyMap(),
        validFolderIds: Set<String> = local.map { it.folderId }.toSet(),
        localFolderRemap: Map<String, String> = emptyMap(),
        folderTypeById: Map<String, String>? = null,
    ): Pair<List<BookshelfEntity>, Report> {
        val localByKey = LinkedHashMap<String, BookshelfEntity>()
        local.forEach { localByKey[bookKey(it.sourceId, it.contentType, it.pathWord)] = it }
        val remoteByKey = LinkedHashMap<String, BookshelfEntity>()
        remote.forEach { remoteByKey[bookKey(it.sourceId, it.contentType, it.pathWord)] = it }

        val keys = LinkedHashSet<String>()
        keys.addAll(localByKey.keys)
        keys.addAll(remoteByKey.keys)

        val output = ArrayList<BookshelfEntity>(keys.size)
        var added = 0
        var updated = 0

        for (key in keys) {
            val l = localByKey[key]
            val r = remoteByKey[key]
            val merged = when {
                l == null && r != null -> {
                    if (r.deletedAt == 0L) added++
                    val folder = resolveFolderId(
                        r.folderId, r.contentType, folderRemap, validFolderIds, folderTypeById,
                    )
                    normalizeMergedBook(r).copy(folderId = folder)
                }
                r == null && l != null -> {
                    val folder = resolveFolderId(
                        l.folderId, l.contentType, localFolderRemap, validFolderIds, folderTypeById,
                    )
                    normalizeMergedBook(l).copy(folderId = folder)
                }
                l != null && r != null -> {
                    val localActive = l.deletedAt == 0L
                    val remoteActive = r.deletedAt == 0L
                    val localTime = touched(l.updatedAt, l.lastReadAt, l.deletedAt)
                    val remoteTime = touched(r.updatedAt, r.lastReadAt, r.deletedAt)
                    if (localActive && remoteActive) {
                        // 共有且都在架：内容按较新者（避免旧云备份拉回本地新进度），
                        // 但文件夹归属无条件以云端为准，保证云端整理结果全覆盖。
                        val base = if (remoteTime > localTime) r else l
                        val folder = resolveFolderId(
                            r.folderId, r.contentType, folderRemap, validFolderIds, folderTypeById,
                        )
                        normalizeMergedBook(base).copy(folderId = folder)
                    } else {
                        // 任一端是墓碑：保持原有「最后变动时刻」胜负规则，防止旧备份复活/误删。
                        val remoteWins = remoteTime > localTime
                        val base = if (remoteWins) r else l
                        val folder = if (remoteWins) {
                            resolveFolderId(
                                r.folderId, r.contentType, folderRemap, validFolderIds, folderTypeById,
                            )
                        } else {
                            resolveFolderId(
                                l.folderId, l.contentType, localFolderRemap, validFolderIds, folderTypeById,
                            )
                        }
                        normalizeMergedBook(base).copy(folderId = folder)
                    }
                }
                else -> continue
            }
            if (l != null && merged != l) updated++
            output += merged
        }
        return output to Report(booksAdded = added, booksUpdated = updated)
    }

    /** 书架与文件夹一起合并（导入/预演共用同一入口，避免两处规则不一致）。 */
    fun mergeBookshelfState(
        localFolders: List<BookshelfFolderEntity>,
        remoteFolders: List<BookshelfFolderEntity>,
        localBooks: List<BookshelfEntity>,
        remoteBooks: List<BookshelfEntity>,
    ): ShelfMergeResult {
        val folderResult = mergeFoldersDetailed(localFolders, remoteFolders)
        val activeFolders = folderResult.folders.filter { it.deletedAt == 0L }
        val folderTypes = folderResult.folders.associate { it.id to it.contentType }
        val (books, bookReport) = mergeBookshelf(
            local = localBooks,
            remote = remoteBooks,
            folderRemap = folderResult.remoteRemap,
            validFolderIds = activeFolders.mapTo(HashSet()) { it.id },
            localFolderRemap = folderResult.localRemap,
            folderTypeById = folderTypes,
        )
        val report = bookReport.copy(
            foldersAdded = folderResult.report.foldersAdded,
            foldersMerged = folderResult.report.foldersMerged,
        )
        return ShelfMergeResult(folderResult.folders, books, report)
    }

    private fun resolveFolderId(
        folderId: String,
        contentType: String,
        remap: Map<String, String>,
        validFolderIds: Set<String>,
        folderTypeById: Map<String, String>?,
    ): String {
        if (folderId.isBlank()) return ""
        val mapped = remap[folderId] ?: folderId
        if (mapped !in validFolderIds) return ""
        val folderType = folderTypeById?.get(mapped)
        if (folderType != null && folderType != contentType) return ""
        return mapped
    }

    /** 修复旧词库写入的简体错字；不改动其它字段。 */
    private fun normalizeMergedBook(book: BookshelfEntity): BookshelfEntity {
        val repaired = ChineseConverter.repairLegacyText(book.title)
        return if (repaired == book.title) book else book.copy(title = repaired)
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
     * 文件夹合并（v1.6.7 书架同步版，保留 v1.6.6 的身份收敛/改名能力）。
     *
     * 规则：
     *  1) 本地/云端各自先按「同类型 id → uid/别名交集 → 同类型同名（仅双方均活跃）」归并重复夹；
     *  2) 云端文件夹按同类型 id → uid/别名 → 同名（双方均活跃）匹配已有本地夹；
     *     共有活动夹的名称与排序以云端为基准（修复本地排序时间较新导致云端改名不生效）；
     *  3) 仅本地或仅云端存在的文件夹都保留（并集）；仅云端的新文件夹沿用远端 id（冲突时换唯一 id）；
     *  4) 墓碑按身份匹配传播，不按名称误删重建的同名新夹；
     *  5) 返回本地/远端旧 id 到规范 id 的映射，书籍归属据此重写，解析不到活动夹的归入未分组。
     */
    fun mergeFoldersDetailed(
        local: List<BookshelfFolderEntity>,
        remote: List<BookshelfFolderEntity>,
    ): FolderMergeResult {
        val merged = ArrayList<BookshelfFolderEntity>()
        val localRemap = HashMap<String, String>()
        val remoteRemap = HashMap<String, String>()

        // 1) 本地文件夹先归一 + 合并重复（旧同步 bug 可能留下的同 uid/同名重复夹）
        val normalizedLocal = local.map { normalizeFolder(it) }
        val parent = IntArray(normalizedLocal.size) { it }
        fun find(x: Int): Int {
            var r = x
            while (parent[r] != r) { parent[r] = parent[parent[r]]; r = parent[r] }
            return r
        }
        fun union(a: Int, b: Int) {
            val ra = find(a); val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }
        for (i in normalizedLocal.indices) {
            for (j in i + 1 until normalizedLocal.size) {
                if (sameLocalFolder(normalizedLocal[i], normalizedLocal[j])) union(i, j)
            }
        }
        val localGroups = LinkedHashMap<Int, MutableList<BookshelfFolderEntity>>()
        normalizedLocal.forEachIndexed { idx, folder ->
            localGroups.getOrPut(find(idx)) { ArrayList() } += folder
        }
        localGroups.values.forEach { group ->
            val canonical = coalesceLocalFolders(group)
            merged += canonical
            group.forEach { localRemap[it.id] = canonical.id }
        }

        // 2) 逐个合并云端文件夹
        var added = 0
        var matched = 0
        remote.map { normalizeFolder(it) }.forEach { raw ->
            var idx = merged.indexOfFirst { it.contentType == raw.contentType && it.id == raw.id }
            if (idx < 0) {
                val rawIds = identityIds(raw)
                idx = merged.indexOfFirst {
                    it.contentType == raw.contentType && identityIds(it).any { id -> id in rawIds }
                }
            }
            if (idx < 0 && raw.deletedAt == 0L) {
                // 同名只合并双方都活跃的文件夹；墓碑不能误删另一端重建的同名新夹
                idx = merged.indexOfFirst {
                    it.contentType == raw.contentType &&
                        it.deletedAt == 0L &&
                        it.name.trim() == raw.name.trim()
                }
            }
            if (idx < 0) {
                val newId = allocateFolderId(raw, merged)
                val created = raw.copy(id = newId)
                merged += created
                remoteRemap[raw.id] = newId
                if (created.deletedAt == 0L) added++
            } else {
                val existing = merged[idx]
                remoteRemap[raw.id] = existing.id
                val bothActive = existing.deletedAt == 0L && raw.deletedAt == 0L
                val allIds = (identityIds(existing) + identityIds(raw))
                    .filter { it.isNotBlank() }
                    .toSortedSet()
                // 规范 uid 保持本地既有 uid 不抖动；其余身份（含本地 id/旧别名）全部保留为别名
                val canonicalUid = existing.uid.ifBlank { existing.id }
                val aliases = allIds.filter { it != canonicalUid }.joinToString(",")
                merged[idx] = existing.copy(
                    // 云端为基准：共有活动夹的名称与排序直接采用云端
                    name = if (bothActive) raw.name else existing.name,
                    sortOrder = if (bothActive) raw.sortOrder else existing.sortOrder,
                    uid = canonicalUid,
                    uidAliases = aliases,
                    updatedAt = maxOf(
                        existing.updatedAt, raw.updatedAt, existing.createdAt,
                        existing.deletedAt, raw.deletedAt,
                    ),
                    // 任一端删除保留墓碑：删掉的文件夹不会因另一端旧备份复活
                    deletedAt = maxOf(existing.deletedAt, raw.deletedAt),
                )
                matched++
            }
        }
        return FolderMergeResult(
            folders = merged,
            localRemap = localRemap,
            remoteRemap = remoteRemap,
            report = Report(foldersAdded = added, foldersMerged = matched),
        )
    }

    /** 兼容旧调用：只关心合并后的文件夹、远端 id 映射与统计。 */
    fun mergeFolders(
        local: List<BookshelfFolderEntity>,
        remote: List<BookshelfFolderEntity>,
    ): Pair<List<BookshelfFolderEntity>, Pair<Map<String, String>, Report>> {
        val result = mergeFoldersDetailed(local, remote)
        return result.folders to (result.remoteRemap to result.report)
    }

    /** 同一端内部是否属于同一个文件夹（重复夹归并）。 */
    private fun sameLocalFolder(a: BookshelfFolderEntity, b: BookshelfFolderEntity): Boolean {
        if (a.contentType != b.contentType) return false
        val idsA = identityIds(a)
        val idsB = identityIds(b)
        if (idsA.any { it in idsB }) return true
        return a.deletedAt == 0L && b.deletedAt == 0L && a.name.trim() == b.name.trim()
    }

    /** 把同一端的一组重复夹收敛成一条：有活动夹则优先保留活动夹，身份/别名取并集。 */
    private fun coalesceLocalFolders(group: List<BookshelfFolderEntity>): BookshelfFolderEntity {
        if (group.size == 1) return group[0]
        val active = group.filter { it.deletedAt == 0L }
        val winner = if (active.isNotEmpty()) {
            active.sortedWith(
                compareByDescending<BookshelfFolderEntity> { effectiveFolderTime(it) }
                    .thenByDescending { it.id }
            ).first()
        } else {
            group.sortedWith(
                compareByDescending<BookshelfFolderEntity> { it.deletedAt }
                    .thenByDescending { it.id }
            ).first()
        }
        val allIds = group.flatMap { identityIds(it) }.filter { it.isNotBlank() }.toSortedSet()
        val canonicalUid = winner.uid.ifBlank { winner.id }
        val aliases = allIds.filter { it != canonicalUid }.joinToString(",")
        val createdAt = group.minOf { it.createdAt }
        val maxUpdated = maxOf(winner.updatedAt, group.maxOf { it.updatedAt })
        return winner.copy(
            uid = canonicalUid,
            uidAliases = aliases,
            createdAt = createdAt,
            updatedAt = maxOf(maxUpdated, createdAt),
            deletedAt = if (active.isNotEmpty()) 0L else group.maxOf { it.deletedAt },
        )
    }

    /** 新文件夹尽量沿用远端 id；本地恰好同 id 时改用远端 uid 或确定性后缀，避免主键覆盖。 */
    private fun allocateFolderId(raw: BookshelfFolderEntity, existing: List<BookshelfFolderEntity>): String {
        val used = existing.mapTo(HashSet()) { it.id }
        if (raw.id.isNotBlank() && raw.id !in used) return raw.id
        val uid = raw.uid.ifBlank { raw.id }
        if (uid.isNotBlank() && uid !in used) return uid
        val base = "folder_${uid.ifBlank { raw.id }.ifBlank { "remote" }}"
        var candidate = base
        var suffix = 1
        while (candidate in used) {
            candidate = "${base}_${suffix++}"
        }
        return candidate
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
