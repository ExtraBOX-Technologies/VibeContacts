package tech.extrabox.vibecontacts.data

import android.provider.ContactsContract.CommonDataKinds.Phone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Better to miss one than to take two people for one. */
class TwinsTest {
    private var next = 0L

    private fun person(
        name: String,
        phone: String? = null,
        mail: String? = null,
        birthday: String? = null,
        type: Int = Phone.TYPE_MOBILE,
        suffix: String = "",
        link: Long? = null,
    ): Person {
        val id = ++next
        val details = listOfNotNull(
            phone?.let { Detail(Kind.Phone, it, type = type) },
            mail?.let { Detail(Kind.Email, it) },
            birthday?.let { Detail(Kind.Birthday, it) },
        )
        val words = name.split(' ', limit = 2)
        return Person(Contact(id, "$id", Name(words[0], words.getOrElse(1) { "" }, suffix = suffix), phone.orEmpty(), details = details), link)
    }

    private fun found(vararg people: Person, apart: Set<Set<Long>> = emptySet()) =
        twins(people.toList(), apart).map { twins -> twins.people.map { it.title } to twins.clue }

    @Test
    fun sameNameAndNumberIsSure() {
        val all = twins(listOf(person("Maya Lindqvist", "+46 70 555 01 01"), person("maya lindqvist", "070-555 01 01"), person("Ben Whitlock", "+441135550102")))
        assertEquals(1, all.size)
        assertTrue(all.single().sure)
        assertEquals(2, all.single().people.size)
    }

    @Test
    fun accentsAndOrderDoNotMatter() {
        assertEquals(Clue.NameAndReach, found(person("Zoë Achterberg", mail = "zoe@example.com"), person("Achterberg, Zoe", mail = "ZOE@example.com")).single().second)
    }

    @Test
    fun theFullerNameIsKept() {
        assertEquals(listOf("Maya Lindqvist", "Maya") to Clue.Reach, found(person("Maya", "0705550101"), person("Maya Lindqvist", "0705550101")).single())
    }

    @Test
    fun aNumberWithoutANameBelongsToWhoHasIt() {
        assertEquals(listOf("Maya Lindqvist", "0705550101"), found(person("", "0705550101"), person("Maya Lindqvist", "0705550101")).single().first)
    }

    @Test
    fun sameFullNameAloneIsWorthAsking() {
        assertEquals(Clue.Name, found(person("Maya Lindqvist", "0705550101"), person("Maya Lindqvist", "0315550199")).single().second)
    }

    @Test
    fun twoAnnasAreNotOne() {
        assertEquals(emptyList<Any>(), found(person("Anna", "0705550101"), person("Anna", "0315550199")))
        assertEquals("nothing speaks against it", 1, found(person("Anna", "0705550101"), person("Anna")).size)
    }

    @Test
    fun anotherBirthdayIsAnotherPerson() {
        assertEquals(emptyList<Any>(), found(person("Jonas Berg", birthday = "1979-01-02"), person("Jonas Berg", birthday = "2009-06-11")))
        assertEquals("one without the year", 1, found(person("Jonas Berg", birthday = "1979-01-02"), person("Jonas Berg", birthday = "--01-02")).size)
    }

    @Test
    fun aFamilyWithOnePhoneAtHomeStaysApart() {
        val home = Phone.TYPE_HOME
        assertEquals(emptyList<Any>(), found(person("Anna Berg", "0315550199", type = home), person("Jonas Berg", "0315550199", type = home)))
        // "Berg" is like both, but that does not make the two of them one.
        val three = twins(listOf(person("Anna Berg", "0315550199", type = home), person("Jonas Berg", "0315550199", type = home), person("Berg", "0315550199", type = home)))
        assertTrue(three.all { twins -> twins.people.size == 2 && twins.people.any { it.title == "Berg" } })
        assertEquals(emptyList<Any>(), found(person("Jonas Berg", "0315550199", suffix = "Sr."), person("Jonas Berg", "0315550199", suffix = "Jr.")))
    }

    @Test
    fun aMobileOnlyTwoShareIsWorthAsking() {
        assertEquals(Clue.Reach, found(person("Mum", "0705550101"), person("Ingrid Berg", "0705550101")).single().second)
        assertEquals(emptyList<Any>(), found(person("Mum", "0705550101"), person("Ingrid Berg", "0705550101"), person("Olle Holm", "0705550101")))
        assertEquals("a mail address for two", emptyList<Any>(), found(person("Mum", mail = "home@example.com"), person("Olle Berg", mail = "home@example.com")))
    }

    @Test
    fun shortNumbersSayNothing() {
        assertEquals(emptyList<Any>(), found(person("Front desk", "100"), person("Olle Holm", "100")))
    }

    @Test
    fun threeOfTheSameAreOneGroup() {
        assertEquals(3, found(person("Maya Lindqvist", "0705550101"), person("Maya Lindqvist", "0705550101"), person("Maya Lindqvist", "0705550101")).single().first.size)
    }

    @Test
    fun aGroupIsAsSureAsItsWeakestPair() {
        assertEquals(Clue.Name, found(person("Maya Lindqvist", "0705550101"), person("Maya Lindqvist", "0705550101"), person("Maya Lindqvist", "0315550199")).single().second)
    }

    @Test
    fun whoTheUserKeptApartStaysApart() {
        val one = person("Maya Lindqvist", "0705550101", link = 5)
        val other = person("Maya Lindqvist", "0705550101", link = 9)
        assertEquals(emptyList<Any>(), found(one, other, apart = setOf(setOf(9L, 5L))))
    }

    @Test
    fun theReasonSaysWhatIsShared() {
        assertEquals("Same name and number", twins(listOf(person("Maya Lindqvist", "0705550101"), person("Maya Lindqvist", "0705550101"))).single().words)
        assertEquals("Same mail address", twins(listOf(person("Maya", mail = "maya@example.com"), person("Maya Lindqvist", mail = "maya@example.com"))).single().words)
    }

    @Test
    fun bothWaysOfKnowingSomeoneStay() {
        assertEquals("Ceramics course, Climbing club", bothHows("Ceramics course", "Climbing club"))
        assertEquals("Ceramics course", bothHows("Ceramics course", "ceramics course "))
        assertEquals("Climbing club", bothHows("", "Climbing club"))
    }

    @Test
    fun manyContactsAreQuick() {
        val people = List(5_000) { person("First$it Last$it", "070${1_000_000 + it}") } + List(200) { person("First$it Last$it", "070${1_000_000 + it}") }
        val start = System.nanoTime()
        assertEquals(200, twins(people).size)
        assertTrue((System.nanoTime() - start) / 1_000_000 < 2_000)
    }
}
