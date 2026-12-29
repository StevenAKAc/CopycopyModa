package com.purecopy.reader

import com.purecopy.reader.feature.download.DownloadExpansionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 下载管理自动展开：活跃作品默认展开，但用户手动折叠后在本次下载期间不得被进度刷新重新展开。 */
class DownloadExpansionPolicyTest {

    @Test
    fun activeWorksAutoExpandOnFirstAppearance() {
        val next = DownloadExpansionPolicy.onActiveChanged(
            active = setOf("A", "B"),
            state = DownloadExpansionPolicy.State(),
        )
        assertEquals(setOf("A", "B"), next.expanded)
        assertEquals(emptySet<String>(), next.userCollapsedActive)
    }

    @Test
    fun userCollapsedActiveWorkStaysCollapsedAcrossProgressAndOtherWorkFinishing() {
        // A、B 同时在下载，均已自动展开
        var state = DownloadExpansionPolicy.onActiveChanged(
            setOf("A", "B"), DownloadExpansionPolicy.State(),
        )
        // 用户折叠 B（B 仍有章节在下载）
        state = DownloadExpansionPolicy.toggle("B", active = setOf("A", "B"), state = state)
        assertFalse("B" in state.expanded)
        assertEquals(setOf("B"), state.userCollapsedActive)

        // 下载进度频繁刷新 / A 完成退出活跃 / 又有新作品 C 加入，都不得把 B 重新展开
        state = DownloadExpansionPolicy.onActiveChanged(setOf("A", "B"), state)
        assertFalse("B" in state.expanded)
        state = DownloadExpansionPolicy.onActiveChanged(setOf("B"), state)
        assertFalse("B" in state.expanded)
        state = DownloadExpansionPolicy.onActiveChanged(setOf("B", "C"), state)
        assertFalse("B" in state.expanded)
        assertTrue("C" in state.expanded)
        assertEquals(setOf("B"), state.userCollapsedActive)
    }

    @Test
    fun manualExpandClearsSuppressionAndAllowsFutureAutoExpand() {
        var state = DownloadExpansionPolicy.onActiveChanged(setOf("A"), DownloadExpansionPolicy.State())
        state = DownloadExpansionPolicy.toggle("A", setOf("A"), state)
        assertFalse("A" in state.expanded)
        state = DownloadExpansionPolicy.toggle("A", setOf("A"), state)
        assertTrue("A" in state.expanded)
        assertTrue(state.userCollapsedActive.isEmpty())
        // 即使之后再次经历活跃刷新，仍保持展开
        state = DownloadExpansionPolicy.onActiveChanged(setOf("A"), state)
        assertTrue("A" in state.expanded)
    }

    @Test
    fun suppressionClearsAfterWorkBecomesInactiveAndRetryAutoExpandsAgain() {
        var state = DownloadExpansionPolicy.onActiveChanged(setOf("A"), DownloadExpansionPolicy.State())
        state = DownloadExpansionPolicy.toggle("A", setOf("A"), state)
        assertFalse("A" in state.expanded)
        // A 下载结束（不再活跃）→ 解除抑制
        state = DownloadExpansionPolicy.onActiveChanged(emptySet(), state)
        assertTrue(state.userCollapsedActive.isEmpty())
        // 之后重试/重新开始下载（再次活跃）→ 恢复默认自动展开
        state = DownloadExpansionPolicy.onActiveChanged(setOf("A"), state)
        assertTrue("A" in state.expanded)
    }

    @Test
    fun collapsingInactiveWorkDoesNotBlockLaterAutoExpandWhenItBecomesActive() {
        // A、B 已自动展开 → B 先下载完（仍保持展开但已不活跃）→ 用户把 B 折叠（不写抑制）
        var state = DownloadExpansionPolicy.onActiveChanged(setOf("A", "B"), DownloadExpansionPolicy.State())
        state = DownloadExpansionPolicy.onActiveChanged(setOf("A"), state)
        state = DownloadExpansionPolicy.toggle("B", setOf("A"), state)
        assertFalse("B" in state.expanded)
        assertTrue(state.userCollapsedActive.isEmpty())
        // 之后 B 重试/重新活跃 → 仍按默认规则自动展开
        state = DownloadExpansionPolicy.onActiveChanged(setOf("A", "B"), state)
        assertTrue("B" in state.expanded)
    }
}
