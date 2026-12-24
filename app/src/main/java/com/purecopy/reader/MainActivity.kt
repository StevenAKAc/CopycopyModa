package com.purecopy.reader

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.purecopy.reader.core.datastore.AppPreferencesRepository
import com.purecopy.reader.core.datastore.ThemeMode
import com.purecopy.reader.core.ui.EinkLauncherIcon
import com.purecopy.reader.core.ui.LocalEinkMode
import com.purecopy.reader.core.ui.theme.PureCopyTheme
import com.purecopy.reader.feature.download.DownloadScheduler
import com.purecopy.reader.feature.main.PureCopyRoot
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import android.content.pm.ActivityInfo
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@AndroidEntryPoint
@OptIn(ExperimentalMaterial3Api::class)
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var appPreferences: AppPreferencesRepository

    @Inject
    lateinit var downloadScheduler: DownloadScheduler

    /**
     * 音量键翻页：当前页面有翻页条时（首页/书架/分类/排行/搜索/详情/目录）由它接管，
     * 没有就照常调音量。阅读器自己处理音量键，不走这里。
     */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.action == android.view.KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                android.view.KeyEvent.KEYCODE_VOLUME_DOWN ->
                    if (com.purecopy.reader.core.ui.EinkPagerKeyRouter.dispatch(forward = true)) return true
                android.view.KeyEvent.KEYCODE_VOLUME_UP ->
                    if (com.purecopy.reader.core.ui.EinkPagerKeyRouter.dispatch(forward = false)) return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onStart() {
        super.onStart()
        // 前台：下载窗口收窄，把带宽让给浏览与阅读
        downloadScheduler.setForeground(true)
    }

    override fun onStop() {
        downloadScheduler.setForeground(false)
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val prefs by appPreferences.settings.collectAsState(initial = null)
            // 大屏模式：实时锁定/放开屏幕方向，不需要重启
            val largeScreen = prefs?.largeScreenMode == true
            // 墨水屏：去动画、去涟漪、白底黑字；设置页可手动开关（普通包默认关）
            val eink = prefs?.einkMode == true
            LaunchedEffect(largeScreen) {
                requestedOrientation = if (largeScreen) {
                    ActivityInfo.SCREEN_ORIENTATION_LOCKED
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
            }
            // 墨水屏模式开着就用黑白灰图标，关掉恢复彩色；运行中切换即时生效
            LaunchedEffect(prefs?.einkMode) {
                val mode = prefs?.einkMode ?: return@LaunchedEffect
                withContext(Dispatchers.IO) { EinkLauncherIcon.sync(applicationContext, mode) }
            }
            PureCopyTheme(
                themeMode = prefs?.themeMode ?: ThemeMode.SYSTEM,
                dynamicColor = prefs?.dynamicColor ?: true,
                einkMode = eink,
            ) {
                CompositionLocalProvider(
                    LocalEinkMode provides eink,
                    // 墨水屏上涟漪就是一帧脏影，直接关掉
                    LocalRippleConfiguration provides if (eink) null else LocalRippleConfiguration.current,
                ) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        PureCopyRoot(einkMode = eink)
                    }
                }
            }
        }
    }
}
