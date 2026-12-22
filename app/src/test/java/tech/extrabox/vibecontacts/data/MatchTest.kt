package tech.extrabox.vibecontacts.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** Notes must stay with the right person, whatever Android does to its own ids. */
class MatchTest {
    private fun contact(id: Long, key: String, name: String, phone: String? = null) =
        Contact(id, key, Name(name), details = listOfNotNull(phone?.let { Detail(Kind.Phone, it) }))

    private fun link(of: Contact, id: Long = 1) = Link(id, of.id, of.key, of.title, of.hints(), "")

    private fun found(link: Link, contacts: List<Contact>, moved: Boolean = false) = match(listOf(link), contacts, moved)[link.id]?.id

    private val maya = contact(7, "a", "Maya", "+46 70 555 01 01")

    @Test
    fun staysWithARenamedContact() {
        assertEquals(7L, found(link(maya), listOf(maya.copy(key = "changed", name = Name("Maya L")))))
    }

    @Test
    fun followsAContactThatGotANewId() {
        assertEquals(90L, found(link(maya), listOf(maya.copy(id = 90))))
    }

    @Test
    fun followsAContactThatWasJoinedWithAnother() {
        assertEquals(90L, found(link(maya), listOf(maya.copy(id = 90, key = "b.a"))))
    }

    @Test
    fun followsAContactThatWasSplit() {
        val joined = maya.copy(key = "a.b")
        assertEquals(90L, found(link(joined), listOf(maya.copy(id = 90, key = "a"))))
    }

    @Test
    fun findsThePersonOnANewPhoneByNameAndNumber() {
        val there = listOf(contact(7, "x", "Somebody else", "123456789"), contact(8, "y", "Maya", "070-555 01 01"))
        assertEquals(8L, found(link(maya), there, moved = true))
    }

    @Test
    fun givesNotesToNobodyRatherThanToTheWrongPerson() {
        assertEquals("another number", null, found(link(maya), listOf(contact(7, "x", "Maya", "999999999")), moved = true))
        assertEquals("another name", null, found(link(maya), listOf(contact(7, "x", "Ben", "+46705550101")), moved = true))
        val bare = contact(5, "p", "Maya")
        assertEquals("two of the same name", null, found(link(bare), listOf(contact(1, "q", "Maya"), contact(2, "r", "Maya")), moved = true))
        assertEquals("the only one of that name", 1L, found(link(bare), listOf(contact(1, "q", "Maya")), moved = true))
    }
}
