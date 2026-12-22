package tech.extrabox.vibecontacts.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PrivateTest {
    private val hour = 60 * 60 * 1000L

    @Test
    fun everyoneIsShownOnceWithWhatWasDone() {
        val now = 1000 * hour
        val shown = lately(
            listOf(
                Activity(1, link = 1, Deed.Viewed, now),
                Activity(2, link = 1, Deed.Call, now - hour),
                Activity(3, link = 1, Deed.Noted, now - 2 * hour),
                Activity(4, link = 2, Deed.Viewed, now - 3 * hour),
                Activity(5, link = 2, Deed.Call, now - 90 * hour),
            ),
        )
        assertEquals(listOf(2L, 4L), shown.map { it.id })
    }
}
