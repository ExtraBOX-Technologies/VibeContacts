package tech.extrabox.vibecontacts.data

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BirthdayTest {
    private val today = LocalDate.of(2026, 12, 22)

    private fun born(id: Long, day: String) =
        Contact(id, "k$id", Name("Person", "$id"), details = listOf(Detail(Kind.Birthday, day)))

    @Test
    fun readsTheWaysADayIsStored() {
        assertEquals(Birthday(3, 7, 1990), Birthday.parse("1990-03-07"))
        assertEquals(Birthday(3, 7, 1990), Birthday.parse("19900307"))
        assertEquals(Birthday(3, 7, 1990), Birthday.parse("1990-03-07T00:00:00Z"))
        assertEquals(Birthday(3, 7), Birthday.parse("--03-07"))
        assertEquals(Birthday(3, 7), Birthday.parse("--0307"))
        assertEquals("Apple's year for no year", Birthday(3, 7), Birthday.parse("1604-03-07"))
        assertNull(Birthday.parse("1990-02-30"))
        assertNull(Birthday.parse("spring"))
    }

    @Test
    fun writesWhatItReads() {
        listOf("1990-03-07", "--03-07", "--02-29").forEach { assertEquals(it, Birthday.parse(it)?.stored) }
    }

    @Test
    fun findsTheNextTwoWeeksAcrossTheNewYear() {
        val people = listOf(born(1, "1990-01-05"), born(2, "1980-12-22"), born(3, "--01-06"), born(4, "2000-12-21"), born(5, "--12-24"))
        val found = upcoming(people, today)
        assertEquals(listOf(2L to 0, 5L to 2, 1L to 14), found.map { it.contact.id to it.days })
        assertEquals(listOf(46, null, 37), found.map { it.age })
    }

    @Test
    fun aLeapDayComesOnThe28thInOtherYears() {
        val leap = Birthday(2, 29, 2000)
        assertEquals(LocalDate.of(2027, 2, 28), leap.next(today))
        assertEquals(LocalDate.of(2028, 2, 29), leap.next(LocalDate.of(2028, 2, 1)))
        assertEquals(LocalDate.of(2028, 2, 28), leap.next(LocalDate.of(2027, 3, 1)).minusDays(1))
    }

    @Test
    fun aNewbornHasNoAgeYet() {
        assertNull(Birthday(12, 24, 2026).age(LocalDate.of(2026, 12, 24)))
        assertEquals(1, Birthday(12, 24, 2026).age(LocalDate.of(2027, 12, 24)))
    }
}
