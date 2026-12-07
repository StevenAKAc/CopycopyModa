package com.purecopy.reader

import com.purecopy.reader.feature.detail.DragScrollSpeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 手感要求：加速的大头提前——2 秒约到半速，3 秒拉满；随后不再变化。
 */
class DragScrollSpeedTest {

    @Test
    fun reachesHalfSpeedByTwoSeconds() {
        val factor = DragScrollSpeed.factor(2f)
        // 满速 8 倍，半速即 4 倍
        assertTrue("2 秒应达到半速附近，实际 $factor", factor in 3.8f..4.4f)
        assertEquals(12f, DragScrollSpeed.step(0f), 0.01f)
    }

    @Test
    fun maxesOutAtThreeSecondsAndStaysThere() {
        assertEquals(8f, DragScrollSpeed.factor(3f), 0.01f)
        assertEquals(8f, DragScrollSpeed.factor(10f), 0.01f)
        assertEquals(96f, DragScrollSpeed.step(10f), 0.01f)
    }

    @Test
    fun acceleratingFasterThanLinear() {
        // 1 秒时的速度明显高于线性插值（线性此时只有 1+7/3≈3.33）
        assertTrue(DragScrollSpeed.factor(1f) < 3.4f)
        assertTrue(DragScrollSpeed.factor(1.5f) > 2.5f)
    }

    @Test
    fun ecoModeCapsBelowTurbo() {
        assertEquals(4f, DragScrollSpeed.factor(10f, DragScrollSpeed.ECO_MAX_FACTOR), 0.01f)
        assertEquals(12f, DragScrollSpeed.step(-5f), 0.01f)
    }
}
