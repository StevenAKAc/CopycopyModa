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
import com.purecopy.reader.core.ui.theme.PureCopyTheme
import com.purecopy.reader.feature.main.PureCopyRoot
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import android.content.pm.ActivityInfo
import androidx.compose.runtime.LaunchedEffect

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var appPreferences: AppPreferencesRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val prefs by appPreferences.settings.collectAsState(initial = null)
            // 大屏模式：实时锁定/放开屏幕方向，不需要重启
            val largeScreen = prefs?.largeScreenMode == true
            LaunchedEffect(largeScreen) {
                requestedOrientation = if (largeScreen) {
                    ActivityInfo.SCREEN_ORIENTATION_LOCKED
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
            }
            PureCopyTheme(
                themeMode = prefs?.themeMode ?: ThemeMode.SYSTEM,
                dynamicColor = prefs?.dynamicColor ?: true,
            ) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    PureCopyRoot()
                }
            }
        }
    }
}
