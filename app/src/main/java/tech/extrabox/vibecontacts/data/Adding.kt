package tech.extrabox.vibecontacts.data

import tech.extrabox.vibecontacts.vcard.ReceivedCard

fun ReceivedCard.draft() = Draft(name, details, photo?.let(PhotoChange::Set) ?: PhotoChange.Keep, wholeName)

/** This contact with what [card] knows that it did not. Nothing already there is changed. */
fun Contact.with(card: ReceivedCard): Draft {
    val known = details.map { it.sameness }.toSet()
    val new = card.details.filter { it.sameness !in known && (it.kind.many || of(it.kind).isEmpty()) }
    val picture = card.photo?.takeIf { photo == null }?.let(PhotoChange::Set) ?: PhotoChange.Keep
    return Draft(if (name.isBlank) card.name else name, details + new, picture)
}

/** The contact a card is most likely about: one with the same number or address, or else the same name. */
fun same(card: ReceivedCard, people: List<Person>): Person? {
    val hints = card.details.filter { it.kind == Kind.Phone || it.kind == Kind.Email }.map { it.sameness }.toSet()
    return people.find { person -> person.contact.hints().any { it in hints } }
        ?: people.filter { plain(it.title) == plain(card.title) }.singleOrNull()
}

/** Who a note may be about: people named in it first, then those the user was last busy with. */
fun suggest(text: String, everyone: Everyone, count: Int = 6): List<Person> {
    val words = plain(text).split(Regex("[^\\p{L}\\p{N}'’-]+")).map { it.removeSuffix("'s").removeSuffix("’s") }.filter { it.length > 1 }.toSet()
    val named = if (words.isEmpty()) {
        emptyList()
    } else {
        everyone.people.map { person ->
            val names = with(person.contact) { listOf(name.first, name.last) + of(Kind.Nickname).map { it.value } }
            person to names.count { it.isNotBlank() && plain(it) in words }
        }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
    }
    val recent = everyone.activity.asSequence().mapNotNull { everyone.byLink[it.link] }
    return (named.asSequence() + recent).distinctBy { it.id }.take(count).toList()
}
