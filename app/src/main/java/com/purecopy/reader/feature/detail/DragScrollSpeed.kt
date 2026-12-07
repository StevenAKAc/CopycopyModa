package com.purecopy.reader.feature.detail

import kotlin.math.pow

/**
 * 长按拖动选章时的边缘自动滚动速度。
 *
 * 曲线经过一次手感调整：加速的“大头”提前，约 2 秒就到半速，3 秒拉满，
 * 长目录（几百话）不必一直等它慢慢爬升。
 */
internal object DragScrollSpeed {

    /** 每帧（16ms）的基础位移，约 750 px/s。 */
    const val BASE_STEP = 12f

    /** 从基础速度到满速所需时间（秒）。 */
    const val RAMP_SECONDS = 3.0f

    /** 曲线指数：2 时 2 秒正好到半速（约 4 倍），3 秒拉满。 */
    const val CURVE_EXPONENT = 2f

    /** 火力全开时的最大倍率（约 5700 px/s）。 */
    const val MAX_FACTOR = 8f

    /** 省电 / 低电量时的最大倍率。 */
    const val ECO_MAX_FACTOR = 4f

    /** 0..1 的进度：2 秒约 0.54，3 秒及以后为 1。 */
    fun progress(heldSeconds: Float): Float {
        val t = (heldSeconds.coerceAtLeast(0f) / RAMP_SECONDS).coerceAtMost(1f)
        return t.pow(CURVE_EXPONENT)
    }

    /** 当前倍率（1 起步，按进度升到 [maxFactor]）。 */
    fun factor(heldSeconds: Float, maxFactor: Float = MAX_FACTOR): Float =
        1f + (maxFactor - 1f) * progress(heldSeconds)

    /** 单帧位移。 */
    fun step(heldSeconds: Float, maxFactor: Float = MAX_FACTOR): Float =
        BASE_STEP * factor(heldSeconds, maxFactor)
}

private fun Float.pow(exponent: Float): Float = this.toDouble().pow(exponent.toDouble()).toFloat()
