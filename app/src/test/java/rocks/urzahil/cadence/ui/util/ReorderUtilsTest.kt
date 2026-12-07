package rocks.urzahil.cadence.ui.util

import org.junit.Assert.assertEquals
import org.junit.Test

class ReorderUtilsTest {

    @Test
    fun reorderingTheWholeListReplacesIt() {
        assertEquals(listOf("c", "a", "b"), mergeReorderedSubset(listOf("a", "b", "c"), listOf("c", "a", "b")))
    }

    @Test
    fun hiddenItemsKeepTheirPlaces() {
        // Only a, c and e were shown (e.g. the Downloaded filter); e was dragged to the top.
        val merged = mergeReorderedSubset(listOf("a", "b", "c", "d", "e"), listOf("e", "a", "c"))
        assertEquals(listOf("e", "b", "a", "d", "c"), merged)
    }

    @Test
    fun itemsThatChangedMeanwhileAreIgnored() {
        // "x" is no longer in the list, and "c" was not part of the shown subset.
        val merged = mergeReorderedSubset(listOf("a", "b", "c"), listOf("x", "b", "a"))
        assertEquals(listOf("b", "a", "c"), merged)
    }
}
