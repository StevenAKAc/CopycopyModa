package com.purecopy.reader.feature.download

/**
 * 下载管理页作品展开状态机（纯函数，便于单测）。
 *
 * 自动展开只负责「第一次出现活跃任务的作品」，用户手动折叠过的活跃作品在本次下载期间保持折叠：
 * 下载进度刷新、其它作品开始/完成任务都不会把它重新展开；任务结束变为非活跃后解除抑制，
 * 之后再次开始下载（如重试）才会重新自动展开。
 */
internal object DownloadExpansionPolicy {

    data class State(
        val expanded: Set<String> = emptySet(),
        /** 用户手动折叠且仍在下载中的作品：在它退出活跃状态前禁止自动展开 */
        val userCollapsedActive: Set<String> = emptySet(),
    )

    fun onActiveChanged(active: Set<String>, state: State): State {
        val stillSuppressed = state.userCollapsedActive.intersect(active)
        val toExpand = active - stillSuppressed
        val nextExpanded = state.expanded + toExpand
        return if (stillSuppressed == state.userCollapsedActive && nextExpanded == state.expanded) {
            state
        } else {
            State(expanded = nextExpanded, userCollapsedActive = stillSuppressed)
        }
    }

    fun toggle(key: String, active: Set<String>, state: State): State {
        return if (key in state.expanded) {
            State(
                expanded = state.expanded - key,
                userCollapsedActive = if (key in active) {
                    state.userCollapsedActive + key
                } else {
                    state.userCollapsedActive
                },
            )
        } else {
            State(
                expanded = state.expanded + key,
                userCollapsedActive = state.userCollapsedActive - key,
            )
        }
    }
}
