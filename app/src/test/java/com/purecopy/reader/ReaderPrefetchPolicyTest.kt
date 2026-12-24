package com.purecopy.reader

import com.purecopy.reader.feature.reader.ReaderInteractionGate
import com.purecopy.reader.feature.reader.ReaderPrefetchPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderPrefetchPolicyTest {
    @Test fun mangaStartsWithinLastFivePages() {
        // 剩余 5 页（当前 + 后面 5 页）开始预取，再多 1 页不触发
        assertTrue(ReaderPrefetchPolicy.shouldPrefetchManga(14, 20))
        assertTrue(ReaderPrefetchPolicy.shouldPrefetchManga(19, 20))
        assertFalse(ReaderPrefetchPolicy.shouldPrefetchManga(13, 20))
    }

    @Test fun novelStartsWithinLastFourPages() {
        assertTrue(ReaderPrefetchPolicy.shouldPrefetchNovel(15, 20))
        assertTrue(ReaderPrefetchPolicy.shouldPrefetchNovel(19, 20))
        assertFalse(ReaderPrefetchPolicy.shouldPrefetchNovel(14, 20))
    }

    @Test fun shortChaptersPrefetchImmediately() {
        assertTrue(ReaderPrefetchPolicy.shouldPrefetchManga(0, 1))
        assertTrue(ReaderPrefetchPolicy.shouldPrefetchNovel(0, 3))
    }

    @Test fun invalidPageOrTotalNeverTriggers() {
        assertFalse(ReaderPrefetchPolicy.shouldPrefetchManga(0, 0))
        assertFalse(ReaderPrefetchPolicy.shouldPrefetchNovel(0, -2))
    }

    @Test fun outOfRangePageClampsSafely() {
        assertTrue(ReaderPrefetchPolicy.shouldPrefetchManga(99, 20))
        assertFalse(ReaderPrefetchPolicy.shouldPrefetchNovel(-5, 20))
        assertFalse(ReaderPrefetchPolicy.shouldPrefetchManga(-1, 20))
    }

    @Test fun interactionGateBlocksWhileOverlayOpenAndBrieflyAfterClose() {
        var now = 1_000L
        val gate = ReaderInteractionGate { now }
        assertTrue(gate.allowContentTap())
        gate.setOverlayOpen(true)
        assertFalse(gate.allowContentTap())
        gate.setOverlayOpen(false, suppressAfterClose = true)
        now += ReaderInteractionGate.DISMISS_GRACE_MS - 1
        assertFalse(gate.allowContentTap())
        now += 1
        assertTrue(gate.allowContentTap())
    }

    @Test fun openingOverlayWithoutClosingDoesNotSuppress() {
        var now = 1_000L
        val gate = ReaderInteractionGate { now }
        gate.setOverlayOpen(false, suppressAfterClose = false)
        assertTrue(gate.allowContentTap())
    }
}
