package tech.extrabox.vibecontacts.data

import android.provider.ContactsContract.CommonDataKinds.Phone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.extrabox.vibecontacts.vcard.ReceivedCard

/** A photo on the wrong person is worse than no photo. */
class LikenessTest {
    private fun details(phone: String?, mail: String?, type: Int = Phone.TYPE_MOBILE) =
        listOfNotNull(phone?.let { Detail(Kind.Phone, it, type = type) }, mail?.let { Detail(Kind.Email, it) })

    private fun person(id: Long, first: String, last: String = "", phone: String? = null, mail: String? = null, type: Int = Phone.TYPE_MOBILE) =
        Person(Contact(id, "$id", Name(first, last), details = details(phone, mail, type)))

    private fun card(first: String, last: String = "", phone: String? = null, mail: String? = null, type: Int = Phone.TYPE_MOBILE) =
        ReceivedCard(Name(first, last), "", details(phone, mail, type), emptyList(), null)

    private fun find(card: ReceivedCard, vararg people: Person) = Likeness(people.toList()).find(card)?.let { likely -> likely.people.map { it.id } to likely.sure }

    @Test
    fun byNameAndNumberOrOnlyAFullName() {
        val maya = person(1, "Maya", "Lindqvist", "+46 70 555 01 01")
        assertEquals(listOf(1L) to true, find(card("Maya", "Lindqvist", "070-555 01 01"), maya, person(2, "Ben", "Whitlock")))
        assertEquals(listOf(1L) to true, find(card("Maya", "Lindqvist"), maya))
        assertEquals("a whole name in one piece", listOf(1L) to true, find(card("Maya Lindqvist"), maya))
    }

    @Test
    fun thoseInTheContactsTwiceBothGetIt() {
        assertEquals(listOf(1L, 2L) to true, find(card("Maya", "Lindqvist", "0705550101"), person(1, "Maya", "Lindqvist", "0705550101"), person(2, "Maya", "Lindqvist", "0705550101")))
    }

    @Test
    fun twoOfTheSameNameAreForTheUser() {
        assertEquals(listOf(1L, 2L) to false, find(card("Maya", "Lindqvist"), person(1, "Maya", "Lindqvist", "0705550101"), person(2, "Maya", "Lindqvist", "0315550199")))
    }

    @Test
    fun partOfANameNeedsTheSameNumber() {
        assertEquals(listOf(1L) to true, find(card("Maya", "Lindqvist", mail = "maya@example.com"), person(1, "Maya", mail = "maya@example.com")))
        assertNull(find(card("Maya", "Lindqvist", mail = "maya@example.com"), person(1, "Maya", phone = "0705550101")))
    }

    @Test
    fun anotherNameWithTheSameMobileIsAQuestion() {
        assertEquals(listOf(1L) to false, find(card("Ingrid", "Berg", "0705550101"), person(1, "Mum", phone = "0705550101")))
    }

    @Test
    fun aFamilyPhoneSaysNothing() {
        assertNull(find(card("Anna", "Berg", "0315550199", type = Phone.TYPE_HOME), person(1, "Jonas", "Berg", "0315550199", type = Phone.TYPE_HOME)))
    }

    @Test
    fun aStrangerIsNobody() = assertNull(find(card("Olle", "Holm", "0705550777"), person(1, "Maya", "Lindqvist", "0705550101")))
}
