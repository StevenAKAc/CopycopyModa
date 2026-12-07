package com.purecopy.reader.feature.detail

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager

/**
 * 拖拽滚动的性能预算。
 *
 * 火力全开（非省电、电量 > 20%）：60fps + 8 倍加速；
 * 否则：约 30fps + 4 倍上限，减少耗电与发热。
 */
internal data class ScrollBudget(
    val frameMillis: Long,
    val maxFactor: Float,
    val turbo: Boolean,
)

internal object ScrollBudgetResolver {

    private const val MIN_BATTERY_PERCENT = 20

    fun resolve(context: Context): ScrollBudget {
        val level = readBatteryPercent(context)
        val saver = runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
            pm?.isPowerSaveMode ?: false
        }.getOrDefault(false)
        val turbo = !saver && level > MIN_BATTERY_PERCENT
        return if (turbo) {
            ScrollBudget(frameMillis = 16L, maxFactor = DragScrollSpeed.MAX_FACTOR, turbo = true)
        } else {
            ScrollBudget(frameMillis = 32L, maxFactor = DragScrollSpeed.ECO_MAX_FACTOR, turbo = false)
        }
    }

    /** 读不到时按 100 处理，避免误判为低电量。 */
    private fun readBatteryPercent(context: Context): Int {
        val sticky = context.registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
        )
        val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        if (level >= 0 && scale > 0) return level * 100 / scale
        return runCatching {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 100
        }.getOrDefault(100)
    }
}
