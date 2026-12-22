package tech.extrabox.vibecontacts.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PicturesTest {
    private val start = Cut.middle(1600, 1200)

    private fun check(cut: Cut) {
        assertTrue("$cut", cut.left >= 0 && cut.top >= 0 && cut.left + cut.side <= cut.width + 0.01f && cut.top + cut.side <= cut.height + 0.01f)
    }

    @Test
    fun startsAsTheLargestSquareInTheMiddle() = assertEquals(Cut(200f, 0f, 1200f, 1600, 1200), start)

    @Test
    fun neverLeavesThePicture() {
        listOf(start.moved(9_000f, 0f), start.moved(-9_000f, -50f), start.scaled(4f).moved(5_000f, 5_000f), start.scaled(0.01f), start.scaled(1_000f)).forEach(::check)
        assertEquals("not down to nothing", 96f, start.scaled(1_000f).side)
        assertEquals("a tiny picture is used whole", 40f, Cut.middle(40, 60).scaled(9f).side)
    }

    @Test
    fun zoomingKeepsTheMiddle() {
        val near = start.scaled(2f)
        assertEquals(800f, near.left + near.side / 2, 0.01f)
        assertEquals(600f, near.top + near.side / 2, 0.01f)
    }

    @Test
    fun theSliderAndTheZoomAgree() {
        listOf(0f, 0.3f, 0.8f, 1f).forEach { assertEquals(it, start.zoomed(it).zoom, 0.001f) }
        assertEquals("nothing to zoom", 0f, Cut.middle(50, 50).zoom)
    }

    @Test
    fun aClipCountsFromTheBottomLeft() {
        // 200 high from the top edge of a picture of 1200: 1000 from the bottom.
        assertEquals(Cut(100f, 0f, 200f, 1600, 1200), clip(listOf(100, 1000, 200, 200), 1600, 1200, 1f, 1600, 1200))
        assertEquals("in a smaller copy", Cut(50f, 0f, 100f, 800, 600), clip(listOf(100, 1000, 200, 200), 1600, 1200, 0.5f, 800, 600))
        assertNull(clip(listOf(0, 0, 0, 0), 1600, 1200, 1f, 1600, 1200))
        assertNull("outside", clip(listOf(5_000, 0, 100, 100), 1600, 1200, 1f, 1600, 1200))
        check(clip(listOf(-9, 20, 283, 283), 300, 300, 1f, 300, 300)!!)
    }
}
