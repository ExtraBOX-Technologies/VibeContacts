package tech.extrabox.vibecontacts.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PeopleTest {
    private fun person(id: Long, first: String, last: String = "", company: String = "") = Person(Contact(id, "$id", Name(first, last), fallbackName = company))

    @Test
    fun aShortNameTellsPeopleApart() {
        val names = People.shortNames(
            listOf(person(1, "Maya", "Lindqvist"), person(2, "Ben", "Whitlock"), person(3, "Maya", "Okafor"), person(4, "Maya"), person(5, "", "", "Three Ovens")),
        )
        assertEquals(mapOf(1L to "Maya L", 2L to "Ben", 3L to "Maya O", 4L to "Maya", 5L to "Three Ovens"), names)
    }
}
