package tech.extrabox.vibecontacts.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTest {
    private fun note(text: String) = Note(1, 1, text, 0, 0)

    private val index = SearchIndex(
        listOf(
            Person(
                Contact(1, "1", Name("Zoë", "Achterberg"), details = listOf(Detail(Kind.Phone, "+31 6 5555 0121"))),
                notes = listOf(note("Met on the night train.\nPlays the cello.")),
            ),
            Person(
                Contact(2, "2", Name("Amara", "Okafor"), details = listOf(
                    Detail(Kind.Work, parts = listOf("Architect", "Okafor & Lee", "")),
                    Detail(Kind.Address, parts = listOf("4 Mill Street", "Leeds", "", "", "UK")),
                )),
                how = "Climbing club",
            ),
            Person(Contact(3, "3", Name("Lee", "Train"))),
        ),
    )

    private fun ids(query: String) = index.find(query).map { it.person.id }

    @Test
    fun findsByNameWithoutAccents() {
        assertEquals(listOf(1L), ids("zoe"))
        assertEquals(listOf(1L), ids("ACHTER"))
    }

    @Test
    fun findsByNotePlaceJobAndHow() {
        assertEquals(listOf(1L), ids("cello"))
        assertEquals(listOf(2L), ids("leeds"))
        assertEquals(listOf(2L), ids("architect"))
        assertEquals(listOf(2L), ids("climbing"))
    }

    @Test
    fun needsAllWordsButTheyMayBeInDifferentPlaces() {
        assertEquals(listOf(2L), ids("amara leeds"))
        assertEquals(emptyList<Long>(), ids("amara cello"))
    }

    @Test
    fun aNameComesBeforeANote() {
        assertEquals(listOf(3L, 1L), ids("train"))
        assertEquals(listOf(3L, 2L), ids("lee"))
    }

    @Test
    fun findsANumberHoweverItIsSpaced() {
        assertEquals(listOf(1L), ids("65555"))
        assertEquals(listOf(1L), ids("6 5555 01"))
    }

    @Test
    fun saysWhereItWasFound() {
        val found = index.find("cello").single()
        assertEquals("Note", found.where)
        assertTrue(found.words!!.contains("cello"))
        assertEquals(null, index.find("zoe").single().where)
    }

    @Test
    fun aLongNoteIsCutAroundTheWord() {
        val text = "word ".repeat(60) + "needle " + "word ".repeat(60)
        val cut = excerpt(text, listOf("needle"))
        assertTrue(cut, "needle" in cut && cut.length < 100)
    }
}
