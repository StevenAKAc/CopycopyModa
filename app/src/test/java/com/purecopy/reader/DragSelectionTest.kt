package com.purecopy.reader

import com.purecopy.reader.feature.detail.DragSelection
import org.junit.Assert.assertEquals
import org.junit.Test

/** 拖动选章：常规为叠加，全选状态下为剔除。 */
class DragSelectionTest {

    private val base = setOf("c1", "c2", "c3")
    private val range = setOf("c2", "c3", "c4")

    @Test
    fun selectModeAddsRangeToBase() {
        assertEquals(setOf("c1", "c2", "c3", "c4"), DragSelection.next(base, range, subtract = false))
    }

    @Test
    fun subtractModeRemovesRangeFromBase() {
        assertEquals(setOf("c1"), DragSelection.next(base, range, subtract = true))
    }

    @Test
    fun subtractEverythingLeavesEmptySelection() {
        assertEquals(emptySet<String>(), DragSelection.next(base, base, subtract = true))
    }
}
