package tech.extrabox.vibecontacts.vcard

import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import java.io.ByteArrayOutputStream
import java.util.Base64
import tech.extrabox.vibecontacts.data.CUSTOM
import tech.extrabox.vibecontacts.data.Detail
import tech.extrabox.vibecontacts.data.Kind

/** Writes vCard 3.0, the version that both Android and Apple devices read. */
fun writeCards(cards: List<Card>): ByteArray {
    val out = ByteArrayOutputStream()
    cards.forEach { CardWriter(out).write(it) }
    return out.toByteArray()
}

private class CardWriter(private val out: ByteArrayOutputStream) {
    private var group = 0

    fun write(card: Card) {
        line("BEGIN:VCARD")
        line("VERSION:3.0")
        val name = card.name
        line("N:" + listOf(name.last, name.first, name.middle, name.prefix, name.suffix).joinToString(";", transform = ::escape))
        line("FN:" + escape(name.full.ifBlank { card.title }))
        card.details.forEach(::detail)
        card.photo?.let { line("PHOTO;ENCODING=b;TYPE=${imageType(it)}:" + Base64.getEncoder().encodeToString(it)) }
        line("END:VCARD")
    }

    private fun detail(detail: Detail) {
        when (detail.kind) {
            Kind.Work -> {
                val (title, company, department) = List(3) { detail.part(it) }
                if (company.isNotBlank() || department.isNotBlank()) {
                    line("ORG:" + listOf(company, department).dropLastWhile(String::isBlank).joinToString(";", transform = ::escape))
                }
                if (title.isNotBlank()) line("TITLE:" + escape(title))
            }
            Kind.Nickname -> line("NICKNAME:" + escape(detail.value))
            Kind.Phone -> typed("TEL", PHONES[detail.type], detail, escape(detail.value))
            Kind.Email -> typed("EMAIL", EMAILS[detail.type], detail, escape(detail.value))
            Kind.Address -> {
                val (street, city, region, postcode, country) = List(5) { escape(detail.part(it)) }
                typed("ADR", ADDRESSES[detail.type], detail, ";;$street;$city;$region;$postcode;$country")
            }
            Kind.Birthday -> line("BDAY:" + detail.value)
            Kind.Website -> named("URL", escape(detail.value), detail.labelText)
            Kind.Date -> named("X-ABDATE", detail.value, if (detail.type == Event.TYPE_ANNIVERSARY) apple("Anniversary") else detail.labelText)
            Kind.Relation -> named("X-ABRELATEDNAMES", escape(detail.value), detail.labelText)
            Kind.Chat -> named("IMPP", escape(detail.value), detail.labelText)
        }
    }

    private fun typed(property: String, types: String?, detail: Detail, value: String) {
        if (detail.type == CUSTOM && detail.label.isNotBlank()) {
            named(property, value, detail.label)
        } else {
            line(property + (types?.let { ";TYPE=$it" } ?: "") + ":" + value)
        }
    }

    /** Neither vCard 3 nor 4 has free labels. This is how Apple writes them, and others read it. */
    private fun named(property: String, value: String, label: String) {
        group++
        line("item$group.$property:$value")
        line("item$group.X-ABLabel:" + escape(label))
    }

    /** Folds long lines, never in the middle of a character. */
    private fun line(text: String) {
        val bytes = text.toByteArray()
        var start = 0
        var room = WIDTH
        while (bytes.size - start > room) {
            var end = start + room
            while (bytes[end].toInt() and 0xC0 == 0x80) end--
            out.write(bytes, start, end - start)
            out.write("\r\n ".toByteArray())
            start = end
            room = WIDTH - 1
        }
        out.write(bytes, start, bytes.size - start)
        out.write("\r\n".toByteArray())
    }

    private companion object {
        const val WIDTH = 75
    }
}

private fun apple(label: String) = "_\$!<$label>!\$_"

private fun escape(text: String): String = text
    .replace("\\", "\\\\")
    .replace("\r\n", "\n")
    .replace("\n", "\\n")
    .replace(",", "\\,")
    .replace(";", "\\;")

private fun imageType(bytes: ByteArray): String =
    if (bytes.size > 3 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte()) "PNG" else "JPEG"

internal val PHONES = mapOf(
    Phone.TYPE_MOBILE to "CELL",
    Phone.TYPE_HOME to "HOME,VOICE",
    Phone.TYPE_WORK to "WORK,VOICE",
    Phone.TYPE_MAIN to "MAIN",
    Phone.TYPE_WORK_MOBILE to "WORK,CELL",
    Phone.TYPE_FAX_HOME to "HOME,FAX",
    Phone.TYPE_FAX_WORK to "WORK,FAX",
    Phone.TYPE_PAGER to "PAGER",
    Phone.TYPE_OTHER to "VOICE",
)

internal val EMAILS = mapOf(
    Email.TYPE_HOME to "INTERNET,HOME",
    Email.TYPE_WORK to "INTERNET,WORK",
    Email.TYPE_MOBILE to "INTERNET,CELL",
    Email.TYPE_OTHER to "INTERNET",
)

internal val ADDRESSES = mapOf(
    StructuredPostal.TYPE_HOME to "HOME",
    StructuredPostal.TYPE_WORK to "WORK",
)
