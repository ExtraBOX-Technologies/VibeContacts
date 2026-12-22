package tech.extrabox.vibecontacts.data

import java.text.Collator
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Someone the app remembers who is not among the contacts, for example because Contact Scopes hides them. */
data class Missing(val link: Link, val notes: List<Note>)

data class Everyone(
    val loaded: Boolean = false,
    /** Sorted as the list shows them. */
    val people: List<Person> = emptyList(),
    val byId: Map<Long, Person> = emptyMap(),
    val byLink: Map<Long, Person> = emptyMap(),
    /** Notes that are not about anyone yet. */
    val loose: List<Note> = emptyList(),
    val missing: List<Missing> = emptyList(),
    val activity: List<Activity> = emptyList(),
    val birthdays: Map<Pair<Long, Int>, Set<Stage>> = emptyMap(),
    val apart: Set<Set<Long>> = emptySet(),
) {
    fun stages(person: Person, year: Int): Set<Stage> = person.link?.let { birthdays[it to year] }.orEmpty()
}

/** Contacts that were just joined, and the way back. */
class Joining(val joined: List<Joined>, val undo: () -> Unit)

/** What a joined contact was made of, and the way back. */
class Parts(val contacts: List<Contact>, val undo: () -> Unit)

/** Contacts and everything the app remembers about them, together. */
class People(
    private val phonebook: Phonebook,
    private val store: Store,
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
) {
    /** Deleted, but it can still be undone. */
    private val leaving = MutableStateFlow<Set<Long>>(emptySet())
    private var farewell: Pair<Contact, Job>? = null

    val everyone: StateFlow<Everyone> = combine(
        phonebook.contacts,
        store.private,
        leaving,
        settings.settings.map { it.lastNameFirst }.distinctUntilChanged(),
    ) { contacts, private, leaving, lastNameFirst ->
        if (contacts == null || !private.loaded) Everyone() else together(contacts, private, leaving, lastNameFirst)
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, Everyone())

    /** Who seems to be in the contacts more than once. Null until that is known. */
    val twins: StateFlow<List<Twins>?> = everyone.map { if (it.loaded) twins(it.people, it.apart) else null }
        .flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(WATCH_MS), null)

    private fun together(contacts: List<Contact>, private: Private, leaving: Set<Long>, lastNameFirst: Boolean): Everyone {
        val moved = store.moved
        val found = match(private.links, contacts, moved)
        follow(private.links, found, moved)

        val links = private.links.filter { it.id in found }.groupBy { found.getValue(it.id).id }
        val notes = private.notes.groupBy { it.link }
        val collator = Collator.getInstance()
        val people = contacts.filter { it.id !in leaving }.map { contact ->
            val own = links[contact.id].orEmpty()
            Person(
                contact,
                link = own.minOfOrNull { it.id },
                how = own.sortedBy { it.id }.map { it.how }.fold("", ::bothHows),
                notes = own.flatMap { notes[it.id].orEmpty() },
            )
        }.map { person -> person to collator.getCollationKey(sortName(person.contact, lastNameFirst)) }
            .sortedWith(compareBy({ initial(it.first.contact, lastNameFirst) == OTHER }, { it.second }))
            .map { it.first }
        val byId = people.associateBy { it.id }
        val byLink = buildMap { found.forEach { (link, contact) -> byId[contact.id]?.let { put(link, it) } } }
        return Everyone(
            loaded = true,
            people = people,
            byId = byId,
            byLink = byLink,
            loose = notes[null].orEmpty(),
            missing = private.links.filter { it.id !in found }.mapNotNull { link ->
                notes[link.id]?.let { Missing(link, it) }
            },
            activity = private.activity.filter { it.link in byLink },
            birthdays = private.birthdays,
            apart = private.apart,
        )
    }

    private fun follow(links: List<Link>, found: Map<Long, Contact>, moved: Boolean) {
        val changed = links.mapNotNull { link ->
            val contact = found[link.id] ?: return@mapNotNull null
            val same = link.contact == contact.id && link.key == contact.key && link.name == contact.title && link.hints == contact.hints()
            if (same) null else link.id to contact
        }.toMap()
        val joined = found.entries.groupBy({ it.value.id }, { it.key }).values.filter { it.size > 1 }.flatMap { same ->
            val into = same.min()
            (same - into).map { it to into }
        }.toMap()
        val strangers = if (moved) links.map { it.id }.filter { it !in found }.toSet() else emptySet()
        joined[settings.settings.value.me]?.let { into -> settings.update { it.copy(me = into) } }
        store.follow(changed - joined.keys, joined, strangers)
        if (moved) store.settled()
    }

    /** Everyone, once they have been read. For work that starts while the app is not open. */
    suspend fun ready(): Everyone? {
        if (phonebook.load() == null) return null
        return everyone.first { it.loaded }
    }

    // region Joining

    /** Makes one contact of each group. The result says what became of them and takes it back, or is null if Android refused. */
    suspend fun join(groups: List<List<Contact>>): Joining? {
        val before = store.private.value.about(groups.flatten().map { it.id }.toSet())
        val me = settings.settings.value.me
        val joined = phonebook.join(groups)
        if (joined.isEmpty()) return null
        return Joining(joined) {
            scope.launch {
                // Apart first. Notes put back earlier would be brought together again.
                if (!phonebook.separate(joined)) return@launch
                store.putBack(before)
                if (before.links.any { it.id == me }) settings.update { it.copy(me = me) }
            }
        }
    }

    /** The other way round, for a contact that turns out to be several people. Null if Android refused. */
    suspend fun takeApart(contact: Contact): Parts? {
        val parts = phonebook.takeApart(contact).ifEmpty { return null }
        store.keepApart(parts)
        return Parts(parts) {
            scope.launch {
                store.keepApart(parts, apart = false)
                phonebook.join(listOf(parts))
            }
        }
    }

    // endregion
    // region Deleting

    /** Takes someone off every screen at once, and out of Android's storage when it can no longer be undone. */
    fun delete(contact: Contact, refused: () -> Unit) {
        finishDeleting()
        leaving.update { it + contact.id }
        farewell = contact to scope.launch {
            delay(UNDO_MS)
            farewell = null
            remove(contact, refused)
        }
    }

    fun keep(contact: Contact) {
        farewell?.takeIf { it.first.id == contact.id }?.second?.cancel()
        farewell = null
        leaving.update { it - contact.id }
    }

    /** Does now what was waiting for an Undo, as the user has moved on. */
    fun finishDeleting() {
        val (contact, waiting) = farewell ?: return
        waiting.cancel()
        farewell = null
        scope.launch { remove(contact) {} }
    }

    private suspend fun remove(contact: Contact, refused: () -> Unit) {
        if (phonebook.delete(contact)) store.forget(contact) else refused()
        leaving.update { it - contact.id }
    }

    // endregion

    /** Moves a note out of Android's storage, where other apps can read it. */
    suspend fun makePrivate(contact: Contact, note: OpenNote): Boolean {
        store.putNote(Store.newId(), contact, note.text, LocalDate.now()).join()
        return phonebook.deleteOpenNote(note)
    }

    companion object {
        /** First names for small places, with a letter of the last name where two people share one. */
        fun shortNames(people: List<Person>): Map<Long, String> {
            val taken = people.groupingBy { it.contact.firstName }.eachCount()
            return people.associate { person ->
                val first = person.contact.firstName
                val last = person.contact.name.last.takeIf { taken.getValue(first) > 1 && person.contact.name.first.isNotBlank() }
                person.id to if (last.isNullOrBlank()) first else "$first ${last.first()}"
            }
        }

        const val UNDO_MS = 6_000L
        private const val WATCH_MS = 5_000L
        const val OTHER = '#'

        fun sortName(contact: Contact, lastNameFirst: Boolean): String = with(contact.name) {
            val order = if (lastNameFirst) listOf(last, first, middle) else listOf(first, middle, last)
            order.filter(String::isNotBlank).joinToString(" ").ifBlank { contact.title }
        }

        fun initial(contact: Contact, lastNameFirst: Boolean): Char =
            plain(sortName(contact, lastNameFirst)).firstOrNull()?.uppercaseChar()?.takeIf(Char::isLetter) ?: OTHER
    }
}
