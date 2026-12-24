package com.purecopy.reader.core.ui

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.purecopy.reader.BuildConfig

/**
 * 墨水屏模式专用应用图标切换。
 *
 * 清单里有两个 launcher activity-alias：
 * - `.LauncherDefault`：默认彩色图标；
 * - `.LauncherEink`：黑白灰图标。
 *
 * 两者由「墨水屏模式」设置实时二选一；切换使用 DONT_KILL_APP，不重启应用。
 * 桌面（MIUI/原生 Launcher）收到组件变更后会刷新图标，回到桌面即可看到变化。
 */
object EinkLauncherIcon {
    private const val ALIAS_DEFAULT = "com.purecopy.reader.LauncherDefault"
    private const val ALIAS_EINK = "com.purecopy.reader.LauncherEink"

    fun sync(context: Context, eink: Boolean) {
        runCatching {
            val pm = context.packageManager
            val defaultComp = ComponentName(context, ALIAS_DEFAULT)
            val einkComp = ComponentName(context, ALIAS_EINK)

            val defaultTarget = !eink
            val einkTarget = eink
            val defaultOn = isEffectivelyEnabled(pm, defaultComp, !BuildConfig.EINK_VARIANT)
            val einkOn = isEffectivelyEnabled(pm, einkComp, BuildConfig.EINK_VARIANT)

            if (defaultTarget != defaultOn || einkTarget != einkOn) {
                // 先启用目标入口，再停用另一个：桌面上不会出现「两个图标」或「零个图标」的窗口
                if (defaultTarget && !defaultOn) {
                    pm.setComponentEnabledSetting(
                        defaultComp,
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                        PackageManager.DONT_KILL_APP,
                    )
                }
                if (einkTarget && !einkOn) {
                    pm.setComponentEnabledSetting(
                        einkComp,
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                        PackageManager.DONT_KILL_APP,
                    )
                }
                if (!defaultTarget && defaultOn) {
                    pm.setComponentEnabledSetting(
                        defaultComp,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP,
                    )
                }
                if (!einkTarget && einkOn) {
                    pm.setComponentEnabledSetting(
                        einkComp,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP,
                    )
                }
            }
        }
    }

    private fun isEffectivelyEnabled(
        pm: PackageManager,
        component: ComponentName,
        manifestDefault: Boolean,
    ): Boolean = when (pm.getComponentEnabledSetting(component)) {
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED -> false
        else -> manifestDefault
    }
}
