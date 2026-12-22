package tech.extrabox.vibecontacts.vcard

import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.extrabox.vibecontacts.data.CUSTOM
import tech.extrabox.vibecontacts.data.Contact
import tech.extrabox.vibecontacts.data.Detail
import tech.extrabox.vibecontacts.data.Kind
import tech.extrabox.vibecontacts.data.Name
import tech.extrabox.vibecontacts.data.OpenNote

class CardTest {
    private val details = listOf(
        Detail(Kind.Work, parts = listOf("Illustrator; painter", "Studio, Fern", "Print")),
        Detail(Kind.Nickname, "May"),
        Detail(Kind.Phone, "+46 70 555 01 01", type = Phone.TYPE_MOBILE),
        Detail(Kind.Phone, "+46 8 555 01 02", type = Phone.TYPE_WORK),
        Detail(Kind.Phone, "+46 8 555 01 03", type = CUSTOM, label = "Summer house"),
        Detail(Kind.Email, "maya@example.com", type = Email.TYPE_HOME),
        Detail(Kind.Birthday, "--12-22"),
        Detail(Kind.Address, parts = listOf("12 Harbour Lane\nDoor B", "Gothenburg", "", "411 01", "Sweden"), type = StructuredPostal.TYPE_HOME),
        Detail(Kind.Website, "https://example.com/maya"),
        Detail(Kind.Date, "2015-06-20", type = Event.TYPE_ANNIVERSARY),
        Detail(Kind.Relation, "Ben Whitlock"),
    )
    private val maya = Contact(
        id = 1,
        key = "k",
        name = Name("Maya", "Lindqvist", prefix = "Dr"),
        details = details,
        openNotes = listOf(OpenNote(9, "SECRET from Android's own notes")),
    )

    private fun written(vararg cards: Card) = writeCards(cards.toList()).decodeToString()

    @Test
    fun everythingChosenComesBackTheSame() {
        val photo = byteArrayOf(-1, -40, -1) + Random.nextBytes(5000)
        val card = readCards(writeCards(listOf(maya.card(details, photo)))).single()
        assertEquals(maya.name, card.name)
        assertEquals(details.map { it.kind to it.text }.toSet(), card.details.map { it.kind to it.text }.toSet())
        assertEquals("Summer house", card.details.single { it.type == CUSTOM && it.kind == Kind.Phone }.label)
        assertEquals(Phone.TYPE_WORK, card.details.single { it.value == "+46 8 555 01 02" }.type)
        assertEquals(Event.TYPE_ANNIVERSARY, card.details.single { it.kind == Kind.Date }.type)
        assertArrayEquals(photo, card.photo)
        assertEquals(emptyList<String>(), card.notes)
    }

    @Test
    fun notesNeverLeave() {
        val card = maya.card(maya.details)
        listOf(written(card), card.text).forEach {
            assertFalse(it, "SECRET" in it)
            assertFalse(it, "NOTE" in it)
        }
    }

    @Test
    fun onlyChosenDetailsLeave() {
        val card = maya.card(details.filter { it.kind == Kind.Email })
        assertTrue("maya@example.com" in written(card))
        listOf("555", "Harbour", "12-22", "Illustrator").forEach {
            assertFalse(it, it in written(card))
            assertFalse(it, it in card.text)
        }
    }

    @Test
    fun linesAreFoldedWithoutBreakingCharacters() {
        val name = "Ångström ".repeat(30).trim()
        val bytes = writeCards(listOf(Card(Name(name), name, emptyList())))
        assertTrue(bytes.decodeToString().split("\r\n").all { it.toByteArray().size <= 75 })
        assertEquals(name, readCards(bytes).single().name.first)
    }

    @Test
    fun readsAnAppleCard() {
        val card = readCards(
            """
            BEGIN:VCARD
            VERSION:3.0
            PRODID:-//Apple Inc.//iPhone OS 18.0//EN
            N:Raman;Priya;;;
            FN:Priya Raman
            ORG:Harbour Clinic;
            item1.TEL;type=pref:+44 7700 900103
            item1.X-ABLabel:_${'$'}!<HomePage>!${'$'}_
            TEL;type=IPHONE;type=CELL;type=VOICE:+44 7700 900104
            BDAY;value=date;X-APPLE-OMIT-YEAR=1604:1604-12-28
            NOTE:Physio\, Tuesdays
            END:VCARD
            """.trimIndent().toByteArray(),
        ).single()
        assertEquals("Priya Raman", card.title)
        assertEquals("--12-28", card.details.single { it.kind == Kind.Birthday }.value)
        assertEquals(2, card.details.count { it.kind == Kind.Phone })
        assertEquals(listOf("Physio, Tuesdays"), card.notes)
    }

    @Test
    fun readsAnOldCardInQuotedPrintable() {
        val card = readCards(
            "BEGIN:VCARD\r\nVERSION:2.1\r\nN;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:=C3=85berg;Zo=C3=AB;;;\r\nTEL;CELL:0555 0101\r\nADR;HOME;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:;;Long street name =\r\n12;Town;;;\r\nEND:VCARD\r\n".toByteArray(),
        ).single()
        assertEquals(Name("Zoë", "Åberg"), card.name)
        assertEquals("Long street name 12", card.details.single { it.kind == Kind.Address }.part(0))
    }

    @Test
    fun readsSeveralCardsAndSkipsRubbish() {
        assertEquals(2, readCards(writeCards(listOf(maya.card(details), Card(Name("Ben"), "Ben", emptyList())))).size)
        assertEquals(0, readCards("hello".toByteArray()).size)
        assertEquals(0, readCards(Random.nextBytes(4000)).size)
        assertEquals("cut off half way", 1, readCards("BEGIN:VCARD\r\nN:A;B\r\nEND:VCARD\r\nBEGIN:VCARD\r\nN:C".toByteArray()).size)
    }

    @Test
    fun aFileNameIsSafe() {
        assertEquals("AC DC.vcf", Card(Name("AC/DC"), "AC/ DC", emptyList()).fileName.replace("  ", " "))
        assertEquals("Contact.vcf", Card(Name(), "///", emptyList()).fileName)
    }

    @Test
    fun readsOneCardAtATimeWithTheChosenPartOfThePhoto() {
        val photo = java.util.Base64.getMimeEncoder(74, "\r\n ".toByteArray()).encodeToString(ByteArray(3_000) { it.toByte() })
        val file = listOf(
            "BEGIN:VCARD", "VERSION:3.0", "FN:Maya Lindqvist",
            "PHOTO;X-ABCROP-RECTANGLE=ABClipRect_1&60&179&181&181&qZ54yqewvBZj2mycxrnqsA==;ENCODING=b;TYPE=JPEG:$photo",
            "END:VCARD", "BEGIN:VCARD", "VERSION:3.0", "FN:Ben Whitlock", "END:VCARD",
        ).joinToString("\r\n")
        val cards = readCards(file.byteInputStream()).iterator()
        val maya = cards.next()
        assertEquals(listOf(60, 179, 181, 181), maya.clip)
        assertEquals(3_000, maya.photo?.size)
        assertEquals("Ben Whitlock", cards.next().title)
        assertEquals(false, cards.hasNext())
    }
}
