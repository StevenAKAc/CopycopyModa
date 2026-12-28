package com.purecopy.reader

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.purecopy.reader.core.cache.DetailCache
import com.purecopy.reader.core.cache.ReaderSessionCache
import com.purecopy.reader.core.network.NetworkClientManager
import com.purecopy.reader.core.text.ChineseConverter
import com.purecopy.reader.core.storage.TempStorageJanitor
import com.purecopy.reader.data.repository.LibraryRepository
import com.purecopy.reader.feature.download.TaskNotificationCenter
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class PureCopyApp : Application(), Configuration.Provider, SingletonImageLoader.Factory {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var networkClientManager: NetworkClientManager

    @Inject
    lateinit var taskNotificationCenter: TaskNotificationCenter

    @Inject
    lateinit var tempStorageJanitor: TempStorageJanitor

    @Inject
    lateinit var libraryRepository: LibraryRepository

    @Inject
    lateinit var detailCache: DetailCache

    @Inject
    lateinit var readerSessionCache: ReaderSessionCache

    override fun onCreate() {
        super.onCreate()
        // 进程一起来就清理上次被杀进程遗留的临时文件（导出/EPUB 暂存、详情与备份写入 .tmp，含旧版本残留）
        tempStorageJanitor.autoCleanupOnStartup()
        // 进程一起来就接上任务通知：WorkManager 在后台拉起进程时也能显示进度/完成
        taskNotificationCenter.start()
        // 修复旧版本/异常合并遗留的孤儿文件夹归属（书还在书架却不在根目录可见）
        libraryRepository.repairOrphanFoldersAsync()
        // 冷启动清空上次会话残留的阅读器页面缓存（内存本身随进程重建为空）
        readerSessionCache.clearOnColdStartAsync()
        // 词库升级后清一次详情缓存，避免旧转换结果长期留在缓存里与其它页面不一致
        val maintenance = getSharedPreferences("app_maintenance", MODE_PRIVATE)
        if (maintenance.getInt("t2s_dict_version", 0) != ChineseConverter.DICTIONARY_VERSION) {
            detailCache.clear()
            // 词库升级后异步修复书架上旧词库写入的简体错字（跨设备同步合并时也会再次修复）
            libraryRepository.repairLegacyShelfTitlesAsync()
            maintenance.edit().putInt("t2s_dict_version", ChineseConverter.DICTIONARY_VERSION).apply()
        }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        return ImageLoader.Builder(context)
            .components {
                add(
                    OkHttpNetworkFetcherFactory(
                        callFactory = { networkClientManager.imageClient }
                    )
                )
            }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, 0.30)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(512L * 1024L * 1024L)
                    .build()
            }
            .crossfade(150)
            .build()
    }
}
