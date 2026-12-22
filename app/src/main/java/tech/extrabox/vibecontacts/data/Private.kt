package tech.extrabox.vibecontacts.data

/** Something the user wants to remember about someone. It never leaves the app when a contact is shared. */
data class Note(
    val id: Long,
    /** The [Link] it belongs to, or null while the user has not said who it is about. */
    val link: Long?,
    val text: String,
    /** The day it is about, as days since 1970. */
    val day: Long,
    val written: Long,
)

/** What was done in the app. Nothing here comes from the phone's call log or messages. */
enum class Deed(val words: String) {
    Viewed("You looked at the card"),
    Call("You pressed Call"),
    Message("You pressed Message"),
    Mail("You pressed Mail"),
    Noted("You wrote a note"),
    Created("You added this contact"),
    Edited("You changed the card"),
    Sent("You sent the card nearby"),
    Shared("You shared the card"),
    Received("You added details from a card"),
    Greeted("You ticked off the birthday"),
}

data class Activity(val id: Long, val link: Long, val deed: Deed, val time: Long)

/**
 * The people the user was last busy with, each once. Something done says more than a look at the card
 * around the same time, so that is what is shown.
 */
fun lately(activity: List<Activity>): List<Activity> = activity.groupBy { it.link }.values.map { own ->
    val last = own.maxBy { it.time }
    own.filter { it.deed != Deed.Viewed && last.time - it.time < A_DAY }.maxByOrNull { it.time } ?: last
}.sortedByDescending { it.time }

private const val A_DAY = 24 * 60 * 60 * 1000L

/** Ties what the app remembers to a contact in Android's storage. */
data class Link(
    val id: Long,
    val contact: Long,
    val key: String,
    val name: String,
    /** Numbers and mail addresses, to find the person again on a new phone. */
    val hints: Set<String>,
    /** How the user knows them, in one line. */
    val how: String,
)

/** Everything the app itself remembers. */
data class Private(
    val links: List<Link> = emptyList(),
    val notes: List<Note> = emptyList(),
    val activity: List<Activity> = emptyList(),
    /** Birthdays already dealt with: the link, the year, and how far it got. */
    val birthdays: Map<Pair<Long, Int>, Set<Stage>> = emptyMap(),
    /** Pairs of links the user said are different people. */
    val apart: Set<Set<Long>> = emptySet(),
    val loaded: Boolean = false,
) {
    /** The part of this that is about [contacts]. */
    fun about(contacts: Set<Long>): Private {
        val own = links.filter { it.contact in contacts }
        val ids = own.map { it.id }.toSet()
        return Private(
            own,
            notes.filter { it.link in ids },
            activity.filter { it.link in ids },
            birthdays.filterKeys { it.first in ids },
            apart.filterTo(HashSet()) { pair -> pair.any { it in ids } },
        )
    }
}

/** Two ways the user knows one person, on the one line there is. */
fun bothHows(one: String, other: String): String = when {
    other.isBlank() || other.trim().equals(one.trim(), ignoreCase = true) -> one
    one.isBlank() -> other
    else -> "$one, $other"
}

/** What has happened around one birthday. */
enum class Stage { RemindedBefore, RemindedOnTheDay, Done }

fun Contact.hints(): Set<String> = (of(Kind.Phone) + of(Kind.Email)).map { it.sameness }.toSet()

/**
 * Finds the contact each link belongs to. Android's ids and keys change when a contact is renamed,
 * joined with another or synced again, and all of them change on a new phone.
 *
 * @param moved whether the app's data came from another phone, where ids meant other people
 */
fun match(links: List<Link>, contacts: List<Contact>, moved: Boolean): Map<Long, Contact> {
    val byKey = contacts.associateBy { it.key }
    val byId = contacts.associateBy { it.id }
    // A contact made by joining two carries both of their keys.
    val byPart = HashMap<String, Contact>()
    contacts.forEach { contact ->
        if ('.' in contact.key) contact.key.split('.').forEach { byPart[it] = contact }
    }
    val byName by lazy { contacts.groupBy { it.title } }
    val hints by lazy { contacts.associate { it.id to it.hints() } }

    fun again(link: Link): Contact? {
        val named = byName[link.name].orEmpty()
        val known = named.filter { contact -> hints.getValue(contact.id).any { it in link.hints } }
        // The name alone will do only if there was never anything else to go by.
        return known.singleOrNull() ?: named.singleOrNull()?.takeIf { link.hints.isEmpty() && hints.getValue(it.id).isEmpty() }
    }
    return buildMap {
        for (link in links) {
            val contact = if (moved) {
                byKey[link.key]?.takeIf { it.title == link.name } ?: again(link)
            } else {
                byKey[link.key] ?: byId[link.contact] ?: byPart[link.key]
                    ?: link.key.split('.').firstNotNullOfOrNull { byKey[it] } ?: again(link)
            }
            if (contact != null) put(link.id, contact)
        }
    }
}
