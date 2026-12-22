package tech.extrabox.vibecontacts.nearby

import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import tech.extrabox.vibecontacts.data.Contact
import tech.extrabox.vibecontacts.data.Detail
import tech.extrabox.vibecontacts.data.Kind
import tech.extrabox.vibecontacts.data.Name
import tech.extrabox.vibecontacts.data.OpenNote
import tech.extrabox.vibecontacts.localsend.DeviceInfo
import tech.extrabox.vibecontacts.localsend.FileOffer
import tech.extrabox.vibecontacts.localsend.FileSink
import tech.extrabox.vibecontacts.localsend.Identity
import tech.extrabox.vibecontacts.localsend.IncomingOffer
import tech.extrabox.vibecontacts.localsend.OutgoingFile
import tech.extrabox.vibecontacts.localsend.Peer
import tech.extrabox.vibecontacts.localsend.ReceiveHost
import tech.extrabox.vibecontacts.localsend.ReceiveServer
import tech.extrabox.vibecontacts.localsend.ReceiveState
import tech.extrabox.vibecontacts.localsend.SavedFile
import tech.extrabox.vibecontacts.localsend.SendException
import tech.extrabox.vibecontacts.localsend.SendFailure
import tech.extrabox.vibecontacts.localsend.Sender
import tech.extrabox.vibecontacts.vcard.card
import tech.extrabox.vibecontacts.vcard.readCards
import tech.extrabox.vibecontacts.vcard.writeCards

/** A card all the way from one device to another, as it is on the other side. */
class CardOverLocalSendTest {
    private val here = Identity.create()
    private val there = Identity.create()
    private val received = CopyOnWriteArrayList<ByteArray>()
    private val refused = CopyOnWriteArrayList<String>()
    private val host = object : ReceiveHost {
        override val info = DeviceInfo(alias = "Receiver", fingerprint = there.fingerprint)
        override val pin: String? = null

        override fun acceptsWithoutAsking(provenFingerprint: String) = false

        override fun wants(file: FileOffer) = file.fileName.endsWith(".vcf")

        override fun onUnwanted(sender: DeviceInfo) {
            refused += sender.alias
        }

        override fun open(offer: IncomingOffer, file: FileOffer) = object : FileSink {
            override val output = ByteArrayOutputStream()

            override fun commit(): SavedFile {
                received += output.toByteArray()
                return SavedFile(file.fileName, file.fileType, "")
            }

            override fun abort() = Unit
        }

        override fun onPeerRegistered(info: DeviceInfo, address: InetAddress) = Unit

        override fun onReceiverCancelled(address: InetAddress, sessionId: String) = Unit
    }
    private val server = ReceiveServer(there, 0, host)
    private val sender = Sender(here) { DeviceInfo(alias = "Sender", fingerprint = here.fingerprint) }
    private val peer = Peer(there.fingerprint, "Receiver", InetAddress.getByName("127.0.0.1"), server.port, true, null, null, 0)

    @After
    fun close() = server.close()

    private fun file(name: String, bytes: ByteArray) = OutgoingFile(name, name, "text/x-vcard", bytes.size.toLong()) { bytes.inputStream() }

    @Test
    fun aReceivedCardHoldsTheChosenDetailsAndNoNotes() = runBlocking {
        val maya = Contact(
            id = 1,
            key = "k",
            name = Name("Maya", "Lindqvist"),
            details = listOf(
                Detail(Kind.Phone, "+46705550101"),
                Detail(Kind.Address, parts = listOf("12 Harbour Lane", "Gothenburg", "", "", "")),
            ),
            openNotes = listOf(OpenNote(4, "Allergic to nuts")),
        )
        val card = maya.card(maya.of(Kind.Phone))
        val sent = async { sender.send(peer, listOf(file(card.fileName, writeCards(listOf(card))))) }
        val offer = withTimeout(10_000) { (server.state.first { it is ReceiveState.Asking } as ReceiveState.Asking).offer }
        server.accept(offer.sessionId, offer.files.map { it.id }.toSet())
        assertEquals(1, sent.await().sent)

        val raw = received.single().decodeToString()
        listOf("NOTE", "nuts", "Harbour").forEach { assertFalse(it, it in raw) }
        val there = readCards(received.single()).single()
        assertEquals("Maya Lindqvist", there.title)
        assertEquals(listOf("+46705550101"), there.details.map { it.value })
        assertTrue(there.notes.isEmpty())
    }

    @Test
    fun anythingElseIsDeclinedWithoutAsking() = runBlocking {
        try {
            withTimeout(10_000) { sender.send(peer, listOf(file("holiday.jpg", ByteArray(100)))) }
            fail("The picture was taken")
        } catch (e: SendException) {
            assertEquals(SendFailure.Declined, e.reason)
        }
        assertEquals(listOf("Sender"), refused)
        assertEquals(ReceiveState.Idle, server.state.value)
    }

    @Test
    fun anotherPortIsTakenWhenTheUsualOneIsInUse() {
        ServerSocket(0).use { other ->
            val second = ReceiveServer(there, other.localPort, host)
            try {
                assertNotEquals(other.localPort, second.port)
            } finally {
                second.close()
            }
        }
    }
}
