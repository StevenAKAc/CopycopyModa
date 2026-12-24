package com.purecopy.reader.feature.reader

import android.os.SystemClock

/**
 * 阅读器内容点击闸门。
 *
 * 关闭设置/目录面板（尤其点空白遮罩）时，这一下点击只应退出面板：
 * - 面板打开期间直接拦掉内容区点击；
 * - 面板关闭后的短暂窗口内也拦掉，避免同一次触摸穿透到正文（例如小说插图被误点成全屏预览）。
 */
class ReaderInteractionGate(
    private val nowMs: () -> Long = { SystemClock.uptimeMillis() },
) {
    @Volatile
    private var overlayOpen: Boolean = false

    @Volatile
    private var suppressUntilMs: Long = 0L

    fun setOverlayOpen(open: Boolean, suppressAfterClose: Boolean = true) {
        overlayOpen = open
        if (!open && suppressAfterClose) {
            suppressUntilMs = nowMs() + DISMISS_GRACE_MS
        }
    }

    fun allowContentTap(): Boolean {
        if (overlayOpen) return false
        return nowMs() >= suppressUntilMs
    }

    companion object {
        const val DISMISS_GRACE_MS = 350L
    }
}
