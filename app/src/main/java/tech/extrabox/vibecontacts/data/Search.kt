package tech.extrabox.vibecontacts.data

import java.text.Normalizer

/** A contact with what the app remembers about them. */
data class Person(
    val contact: Contact,
    val link: Long? = null,
    val how: String = "",
    val notes: List<Note> = emptyList(),
) {
    val id: Long get() = contact.id
    val title: String get() = contact.title
}

/** Someone found, and the words that gave them away when it was not their name. */
data class Found(val person: Person, val where: String? = null, val words: String? = null)

private val MARKS = Regex("\\p{Mn}+")

/** Lower case and without accents, so "zoe" finds "Zoë". */
fun plain(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "").lowercase()

/** Finds people by anything the user may remember: name, how they know them, notes, places, jobs, numbers. */
class SearchIndex(people: List<Person>) {
    private class Field(val where: String?, val text: String, val rank: Int) {
        val plain = plain(text)
        val digits = if (where == Kind.Phone.title) text.filter(Char::isDigit) else ""

        fun has(term: String, number: String): Boolean =
            term in plain || number.length >= MIN_DIGITS && number in digits
    }

    private class Entry(val person: Person, val fields: List<Field>) {
        val name = plain(person.title)
    }

    private val entries = people.map { person ->
        Entry(
            person,
            buildList {
                add(Field(null, person.title, 0))
                if (person.how.isNotBlank()) add(Field("How you know them", person.how, 1))
                person.contact.details.forEach { add(Field(it.kind.title, it.shown.replace('\n', ' '), 2)) }
                person.notes.forEach { add(Field("Note", it.text, 3)) }
                person.contact.openNotes.forEach { add(Field("Note", it.text, 3)) }
            },
        )
    }

    fun find(query: String): List<Found> {
        val terms = plain(query).split(' ', ',').filter(String::isNotBlank)
        if (terms.isEmpty()) return emptyList()
        // A number is often typed with spaces in it.
        val number = query.filter(Char::isDigit).takeIf { query.none(Char::isLetter) && it.length >= MIN_DIGITS }
        return entries.mapNotNull { entry -> look(entry, if (number == null) terms else listOf(number)) }
            .sortedWith(compareBy({ it.first }, { it.second.person.title.lowercase() }))
            .map { it.second }
    }

    private fun look(entry: Entry, terms: List<String>): Pair<Int, Found>? {
        var best: Field? = null
        var rank = 0
        for (term in terms) {
            val number = term.takeIf { it.all(Char::isDigit) }.orEmpty()
            val field = entry.fields.filter { it.has(term, number) }.minByOrNull { it.rank } ?: return null
            if (field.rank >= rank) {
                rank = field.rank
                best = field
            }
        }
        val begins = entry.name.split(' ').any { word -> terms.any(word::startsWith) }
        val where = best?.where
        val words = if (where == null) null else excerpt(best.text, terms)
        return (rank * 2 + if (begins) 0 else 1) to Found(entry.person, where, words)
    }

    private companion object {
        const val MIN_DIGITS = 3
    }
}

/** The part of a long text around the first of [terms], on one line. */
fun excerpt(text: String, terms: List<String>, length: Int = 90): String {
    val line = text.replace(Regex("\\s+"), " ").trim()
    if (line.length <= length) return line
    val at = terms.map { plain(line).indexOf(it) }.filter { it >= 0 }.minOrNull() ?: 0
    var start = (at - length / 3).coerceIn(0, line.length - length)
    // Begin at a word.
    if (start > 0) start = line.indexOf(' ', start).takeIf { it in 0..at }?.plus(1) ?: start
    val end = (start + length).coerceAtMost(line.length)
    return (if (start > 0) "…" else "") + line.substring(start, end).trim() + if (end < line.length) "…" else ""
}
