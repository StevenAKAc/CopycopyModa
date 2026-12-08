package com.purecopy.reader.core.update

import com.purecopy.reader.data.repository.LibraryRepository
import com.purecopy.reader.domain.model.ContentType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

/**
 * 阅读期间的后台静默追更。
 *
 * 约束（用户明确要求）：
 * - 漫画与轻小说都要覆盖；
 * - **时空错峰**：两轮全量之间留随机间隔，单轮内部用 2 并发 + 每部随机延迟，
 *   避免退出阅读瞬间打出几十个请求，跟阅读器的图片加载抢带宽；
 * - **无 GUI**：不弹窗、不提示，结果直接写进书架（靠 hasUpdate 红点体现）；
 * - 同一时刻只允许一轮在跑（互斥），阅读器重复进入不会叠加任务。
 */
@Singleton
class SilentUpdateScheduler @Inject constructor(
    private val libraryRepository: LibraryRepository,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private var sessionJob: Job? = null

    /** 进入阅读器时调用；已在跑则不重复启动。 */
    fun startSession() {
        if (sessionJob?.isActive == true) return
        sessionJob = scope.launch {
            // 首次不立刻打网络：刚进阅读器时图片请求最密集
            delay(Random.nextLong(FIRST_DELAY_MIN_MS, FIRST_DELAY_MAX_MS))
            while (isActive) {
                runPass()
                delay(Random.nextLong(INTERVAL_MIN_MIN, INTERVAL_MAX_MIN) * 60_000L)
            }
        }
    }

    /** 退出阅读器时调用。 */
    fun stopSession() {
        sessionJob?.cancel()
        sessionJob = null
    }

    private suspend fun runPass() {
        mutex.withLock {
            listOf(ContentType.MANGA, ContentType.NOVEL).forEachIndexed { index, type ->
                if (index > 0) {
                    // 两轮之间错开，避免漫画+小说的请求在同一秒叠加
                    delay(Random.nextLong(PASS_GAP_MIN_MS, PASS_GAP_MAX_MS))
                }
                runCatching {
                    libraryRepository.checkBookshelfUpdates(
                        type = type,
                        concurrency = SILENT_CONCURRENCY,
                        jitterMs = SILENT_JITTER_MS,
                    )
                }
            }
        }
    }

    companion object {
        private const val FIRST_DELAY_MIN_MS = 8_000L
        private const val FIRST_DELAY_MAX_MS = 20_000L
        private const val PASS_GAP_MIN_MS = 5_000L
        private const val PASS_GAP_MAX_MS = 12_000L
        private const val INTERVAL_MIN_MIN = 25L
        private const val INTERVAL_MAX_MIN = 40L

        /** 静默模式压到 2 并发，比手动追更的 3 并发更保守。 */
        private const val SILENT_CONCURRENCY = 2
        private const val SILENT_JITTER_MS = 6_000L
    }
}
