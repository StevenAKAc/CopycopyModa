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
import com.purecopy.reader.core.network.NetworkClientManager
import com.purecopy.reader.core.storage.TempStorageJanitor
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

    override fun onCreate() {
        super.onCreate()
        // 进程一起来就清理上次被杀进程遗留的临时文件（导出/EPUB 暂存、详情与备份写入 .tmp，含旧版本残留）
        tempStorageJanitor.autoCleanupOnStartup()
        // 进程一起来就接上任务通知：WorkManager 在后台拉起进程时也能显示进度/完成
        taskNotificationCenter.start()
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
