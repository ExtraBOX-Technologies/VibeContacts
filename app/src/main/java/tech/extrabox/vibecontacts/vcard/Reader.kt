package tech.extrabox.vibecontacts.vcard

import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.util.Base64
import tech.extrabox.vibecontacts.data.Birthday
import tech.extrabox.vibecontacts.data.CUSTOM
import tech.extrabox.vibecontacts.data.Detail
import tech.extrabox.vibecontacts.data.Kind
import tech.extrabox.vibecontacts.data.Name

/** Reads the cards in a vCard file, versions 2.1 to 4.0. What it does not know is skipped. */
fun readCards(bytes: ByteArray): List<ReceivedCard> = readCards(bytes.inputStream()).toList()

/** The same, one card at a time. An address book full of photos may not fit in memory. */
fun readCards(input: InputStream): Sequence<ReceivedCard> = sequence {
    var current: MutableList<Property>? = null
    // Bytes stay bytes until the character set of each line is known.
    for (line in unfold(input.bufferedReader(Charsets.ISO_8859_1).lineSequence())) {
        val property = Property.parse(line) ?: continue
        when {
            property.name == "BEGIN" && property.raw.equals("VCARD", true) -> current = mutableListOf()
            property.name == "END" && property.raw.equals("VCARD", true) -> {
                current?.let(::build)?.takeUnless { it.isBlank }?.let { yield(it) }
                current = null
            }
            else -> current?.add(property)
        }
    }
}

private fun unfold(lines: Sequence<String>): Sequence<String> = sequence {
    var last: StringBuilder? = null
    for (line in lines) {
        val open = last
        when {
            open != null && line.isNotEmpty() && (line[0] == ' ' || line[0] == '\t') -> open.append(line, 1, line.length)
            // Quoted-printable has its own way to continue a line.
            open != null && open.endsWith("=") && QUOTED.containsMatchIn(open.substring(0, open.indexOf(":").coerceAtLeast(0))) -> {
                open.setLength(open.length - 1)
                open.append(line)
            }
            else -> {
                if (open != null) yield(open.toString())
                last = StringBuilder(line)
            }
        }
    }
    last?.let { yield(it.toString()) }
}

private val QUOTED = Regex("QUOTED-PRINTABLE", RegexOption.IGNORE_CASE)

private class Property(val group: String?, val name: String, val parameters: Map<String, List<String>>, val raw: String) {
    val types: Set<String> = parameters["TYPE"].orEmpty().map(String::uppercase).toSet()

    fun has(type: String) = type in types

    /** The value as written, in the right characters but still escaped. */
    val value: String by lazy {
        val charset = parameters["CHARSET"]?.firstOrNull()?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
        val bytes = raw.toByteArray(Charsets.ISO_8859_1)
        (if (parameters["ENCODING"].orEmpty().any { it.equals("QUOTED-PRINTABLE", true) }) unquote(bytes) else bytes).toString(charset)
    }

    val text: String by lazy { unescape(value).trim() }

    /** The value cut at every separator that is not escaped. */
    fun split(separator: Char = ';'): List<String> {
        val parts = mutableListOf(StringBuilder())
        var index = 0
        while (index < value.length) {
            val char = value[index]
            when {
                char == '\\' && index + 1 < value.length -> parts.last().append(char).append(value[++index])
                char == separator -> parts += StringBuilder()
                else -> parts.last().append(char)
            }
            index++
        }
        return parts.map { unescape(it.toString()).trim() }
    }

    companion object {
        fun parse(line: String): Property? {
            var quoted = false
            val colon = line.indices.firstOrNull { index ->
                if (line[index] == '"') quoted = !quoted
                line[index] == ':' && !quoted
            } ?: return null
            val head = line.substring(0, colon).split(';')
            val parameters = HashMap<String, MutableList<String>>()
            head.drop(1).forEach { parameter ->
                // Version 2.1 writes TEL;CELL where later ones write TEL;TYPE=CELL.
                val name = parameter.substringBefore('=', "").uppercase().ifEmpty {
                    if (parameter.uppercase() in ENCODINGS) "ENCODING" else "TYPE"
                }
                parameters.getOrPut(name) { mutableListOf() } +=
                    parameter.substringAfter('=').trim('"').split(',').map { it.trim('"', ' ') }
            }
            val full = head[0].trim()
            return Property(
                full.substringBeforeLast('.', "").lowercase().ifEmpty { null },
                full.substringAfterLast('.').uppercase(),
                parameters,
                line.substring(colon + 1),
            )
        }

        private val ENCODINGS = setOf("QUOTED-PRINTABLE", "BASE64", "8BIT", "7BIT")
    }
}

private fun unquote(bytes: ByteArray): ByteArray {
    val out = ByteArrayOutputStream(bytes.size)
    var index = 0
    while (index < bytes.size) {
        val value = if (bytes[index] == '='.code.toByte() && index + 2 < bytes.size) {
            String(bytes, index + 1, 2, Charsets.US_ASCII).toIntOrNull(16)
        } else {
            null
        }
        if (value == null) out.write(bytes[index].toInt()) else out.write(value)
        index += if (value == null) 1 else 3
    }
    return out.toByteArray()
}

private fun unescape(text: String): String {
    if ('\\' !in text) return text
    val out = StringBuilder()
    var index = 0
    while (index < text.length) {
        val char = text[index]
        if (char == '\\' && index + 1 < text.length) {
            val next = text[++index]
            out.append(if (next == 'n' || next == 'N') '\n' else next)
        } else {
            out.append(char)
        }
        index++
    }
    return out.toString()
}

private fun build(properties: List<Property>): ReceivedCard {
    val labels = properties.filter { it.name == "X-ABLABEL" && it.group != null }
        .associate { it.group to it.text.removePrefix("_$!<").removeSuffix(">!\$_") }
    val details = mutableListOf<Detail>()
    val notes = mutableListOf<String>()
    var name = Name()
    var formatted = ""
    var title = ""
    var organisation = emptyList<String>()
    var photo: ByteArray? = null
    var clip: List<Int>? = null

    fun add(kind: Kind, value: String, type: Int, label: String?) {
        if (value.isBlank()) return
        val known = label?.let { word -> kind.labels.find { it.text.equals(word, true) } }
        details += Detail(
            kind,
            value = value,
            type = if (label == null) type else known?.code ?: CUSTOM,
            label = if (label == null || known != null) "" else label,
        )
    }

    for (property in properties) {
        val label = labels[property.group]?.takeIf(String::isNotBlank)
        when (property.name) {
            "N" -> property.split().let { parts ->
                fun part(index: Int) = parts.getOrElse(index) { "" }
                name = Name(first = part(1), last = part(0), middle = part(2), prefix = part(3), suffix = part(4))
            }
            "FN" -> if (formatted.isEmpty()) formatted = property.text
            "NICKNAME" -> property.text.takeIf(String::isNotBlank)?.let { details += Detail(Kind.Nickname, it) }
            "ORG" -> if (organisation.isEmpty()) organisation = property.split()
            "TITLE" -> if (title.isEmpty()) title = property.text
            "TEL" -> add(Kind.Phone, property.text.removePrefix("tel:"), phoneType(property), label)
            "EMAIL" -> add(Kind.Email, property.text, placeType(property, Email.TYPE_HOME, Email.TYPE_WORK, Email.TYPE_OTHER), label)
            "ADR" -> address(property, label)?.let(details::add)
            "BDAY" -> Birthday.parse(property.text)?.let { details += Detail(Kind.Birthday, it.stored) }
            "ANNIVERSARY", "X-ANNIVERSARY" -> Birthday.parse(property.text)?.let {
                details += Detail(Kind.Date, it.stored, type = Event.TYPE_ANNIVERSARY)
            }
            "X-ABDATE" -> Birthday.parse(property.text)?.let { add(Kind.Date, it.stored, Event.TYPE_OTHER, label) }
            "URL" -> add(Kind.Website, property.text, Kind.Website.labels.first().code, label)
            "X-ABRELATEDNAMES", "RELATED" ->
                add(Kind.Relation, property.text, Kind.Relation.labels.first().code, label ?: property.types.firstOrNull()?.lowercase()?.replaceFirstChar(Char::uppercase))
            "IMPP" -> add(Kind.Chat, property.text, CUSTOM, label ?: property.text.substringBefore(':', "").ifEmpty { null })
            "NOTE" -> property.text.takeIf(String::isNotBlank)?.let(notes::add)
            "PHOTO" -> if (photo == null) {
                photo = picture(property)
                clip = clip(property)
            }
        }
    }
    if (organisation.any(String::isNotBlank) || title.isNotBlank()) {
        details.add(0, Detail(Kind.Work, parts = listOf(title, organisation.getOrElse(0) { "" }, organisation.drop(1).joinToString(", "))))
    }
    val company = organisation.firstOrNull().orEmpty()
    // Some apps only write the whole name. Taking it apart is left to Android, which knows how names work.
    val whole = name.isBlank && formatted.isNotBlank() && formatted != company
    if (whole) name = Name(first = formatted)
    return ReceivedCard(name, formatted.ifBlank { company }, details.distinctBy { it.sameness }, notes, photo, whole, clip)
}

private fun phoneType(property: Property): Int = when {
    property.has("FAX") -> if (property.has("WORK")) Phone.TYPE_FAX_WORK else Phone.TYPE_FAX_HOME
    property.has("PAGER") -> Phone.TYPE_PAGER
    property.has("CELL") || property.has("IPHONE") -> if (property.has("WORK")) Phone.TYPE_WORK_MOBILE else Phone.TYPE_MOBILE
    property.has("MAIN") -> Phone.TYPE_MAIN
    property.has("WORK") -> Phone.TYPE_WORK
    property.has("HOME") -> Phone.TYPE_HOME
    else -> Phone.TYPE_OTHER
}

private fun placeType(property: Property, home: Int, work: Int, other: Int): Int = when {
    property.has("WORK") -> work
    property.has("HOME") -> home
    else -> other
}

private fun address(property: Property, label: String?): Detail? {
    val parts = property.split()
    fun part(index: Int) = parts.getOrElse(index) { "" }
    val street = listOf(part(2), part(1), part(0)).filter(String::isNotBlank).joinToString("\n")
    val detail = Detail(
        Kind.Address,
        parts = listOf(street, part(3), part(4), part(5), part(6)),
        type = if (label == null) {
            placeType(property, StructuredPostal.TYPE_HOME, StructuredPostal.TYPE_WORK, StructuredPostal.TYPE_OTHER)
        } else {
            CUSTOM
        },
        label = label.orEmpty(),
    )
    return detail.takeUnless { it.isBlank }
}

/** Only pictures inside the card. One that is a web address would have to be fetched, which would tell on the user. */
private fun picture(property: Property): ByteArray? {
    val data = when {
        property.raw.startsWith("data:", true) -> property.raw.substringAfter("base64,", "")
        property.parameters["ENCODING"].orEmpty().any { it.equals("b", true) || it.equals("BASE64", true) } -> property.raw
        else -> ""
    }
    if (data.isBlank()) return null
    return runCatching { Base64.getMimeDecoder().decode(data) }.getOrNull()?.takeIf { it.isNotEmpty() }
}

/** Apple sends the whole picture, and says which part to show: ABClipRect_1&left&bottom&width&height&checksum. */
private fun clip(property: Property): List<Int>? =
    property.parameters["X-ABCROP-RECTANGLE"]?.firstOrNull()?.split('&')?.drop(1)?.take(4)?.mapNotNull(String::toIntOrNull)?.takeIf { it.size == 4 }
