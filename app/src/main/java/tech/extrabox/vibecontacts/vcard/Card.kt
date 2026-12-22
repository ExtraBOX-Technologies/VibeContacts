package tech.extrabox.vibecontacts.vcard

import tech.extrabox.vibecontacts.data.Contact
import tech.extrabox.vibecontacts.data.Detail
import tech.extrabox.vibecontacts.data.Name

/**
 * A contact card on its way out of the app. It has no place for notes, for how the user knows someone
 * or for what they did in the app, so no way of sharing can send those along by mistake.
 */
class Card(
    val name: Name,
    /** Shown when there is no name, such as a company. */
    val title: String,
    val details: List<Detail>,
    val photo: ByteArray? = null,
) {
    /** The card as a few readable lines, for a device that has no use for a contact file. */
    val text: String
        get() = buildList {
            add(title)
            details.forEach { add("${it.labelText}: ${it.shown.replace("\n", ", ")}") }
        }.joinToString("\n")

    val fileName: String
        get() = title.filterNot { it.isISOControl() || it in "/\\:*?\"<>|" }.trim().trimStart('.').take(80).ifBlank { "Contact" } + ".vcf"
}

/** What of a contact to pass on: its name, and only the [details] that were chosen. */
fun Contact.card(details: Collection<Detail>, photo: ByteArray? = null): Card =
    Card(name, title, this.details.filter { it in details }, photo)

/** A contact card that came in. Unlike a [Card] it can hold notes, as other apps do write them. */
class ReceivedCard(
    val name: Name,
    val fallbackName: String,
    val details: List<Detail>,
    val notes: List<String>,
    val photo: ByteArray?,
    /** The sender only wrote the whole name, which is now in [Name.first]. */
    val wholeName: Boolean = false,
    /** The part of [photo] to show, if the sender chose one: left, bottom, width and height, from the bottom left. */
    val clip: List<Int>? = null,
) {
    val title: String
        get() = name.full.ifBlank { fallbackName }
            .ifBlank { details.firstOrNull()?.text.orEmpty() }
            .ifBlank { "No name" }

    val isBlank: Boolean get() = name.isBlank && fallbackName.isBlank() && details.isEmpty()
}
