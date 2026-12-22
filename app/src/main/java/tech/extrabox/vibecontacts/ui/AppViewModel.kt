package tech.extrabox.vibecontacts.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import java.time.LocalDate
import kotlinx.coroutines.launch
import tech.extrabox.vibecontacts.app
import tech.extrabox.vibecontacts.data.Contact
import tech.extrabox.vibecontacts.data.Deed
import tech.extrabox.vibecontacts.data.Draft
import tech.extrabox.vibecontacts.data.FoundPhoto
import tech.extrabox.vibecontacts.data.Note
import tech.extrabox.vibecontacts.data.OpenNote
import tech.extrabox.vibecontacts.data.Person
import tech.extrabox.vibecontacts.data.PhotoChange
import tech.extrabox.vibecontacts.data.Saved
import tech.extrabox.vibecontacts.data.Source
import tech.extrabox.vibecontacts.data.Store
import tech.extrabox.vibecontacts.data.Upcoming
import tech.extrabox.vibecontacts.data.Stage
import tech.extrabox.vibecontacts.data.Waiting
import tech.extrabox.vibecontacts.data.draft
import tech.extrabox.vibecontacts.data.with
import tech.extrabox.vibecontacts.vcard.ReceivedCard
import tech.extrabox.vibecontacts.vcard.readCards

enum class Tab(val label: String) { Home("Home"), Contacts("Contacts"), Nearby("Nearby") }

sealed interface Screen {
    data class Card(val contact: Long) : Screen

    data object Edit : Screen

    data class WriteNote(val note: Long) : Screen

    data object Search : Screen

    data object Activity : Screen

    data object Missing : Screen

    data object Settings : Screen

    data object Twins : Screen

    data object Photos : Screen
}

/** Something that just happened, with a way back. */
class Undo(val text: String, val onUndo: (() -> Unit)? = null)

/** Cards to look at before they are added. */
class Looking(val cards: List<ReceivedCard>, val from: String?, val waiting: Waiting?)

/** A change Android did not let the app make. [onCard] if another app makes it on the card, not while editing. */
class Refused(val before: Contact?, val draft: Draft, val onCard: Boolean = false)

/** Where the user is. Survives rotation; the data itself lives in the app's stores. */
class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application.app
    val everyone = app.people.everyone
    val settings = app.settings.settings

    var tab by mutableStateOf(Tab.Home)
        private set
    val stack = mutableStateListOf<Screen>()
    var searchText by mutableStateOf("")

    var editing by mutableStateOf<EditState?>(null)
        private set

    /** The contact whose card is about to be shared. */
    var sharing by mutableStateOf<Long?>(null)
    var looking by mutableStateOf<Looking?>(null)
    var refused by mutableStateOf<Refused?>(null)

    /** Details from another app, while the user picks who they belong to. */
    var addTo by mutableStateOf<Draft?>(null)
    var undo by mutableStateOf<Undo?>(null)

    /** A picture the user is cutting a photo from. */
    var cropping by mutableStateOf<Cropping?>(null)

    /** A photo from another app, while the user picks whose it is. */
    var photoFor by mutableStateOf<ByteArray?>(null)

    fun open(screen: Screen) {
        stack += screen
    }

    fun back() {
        if (stack.lastOrNull() == Screen.Edit) return finishEditing()
        if (stack.lastOrNull() == Screen.Photos) app.photos.stop()
        if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
    }

    fun show(tab: Tab) {
        if (editing != null) finishEditing()
        stack.clear()
        this.tab = tab
    }

    fun openCard(contact: Long) {
        if (stack.lastOrNull() == Screen.Card(contact)) return
        stack += Screen.Card(contact)
        app.scope.launch { app.people.ready()?.byId?.get(contact)?.let { app.store.record(it.contact, Deed.Viewed) } }
    }

    // region Editing

    fun setPhoto(contact: Contact, jpeg: ByteArray) = save(contact, Draft(contact.name, contact.details, PhotoChange.Set(jpeg)))

    fun edit(contact: Contact?, given: Draft? = null) {
        editing = EditState(contact, given)
        if (stack.lastOrNull() != Screen.Edit) stack += Screen.Edit
    }

    /** Leaving is saving. What was there before is one Undo away. */
    fun finishEditing() {
        val edit = editing ?: return
        editing = null
        stack.remove(Screen.Edit)
        val draft = edit.draft()
        val before = edit.before
        when {
            before == null -> if (!draft.isBlank) create(draft)
            edit.isChanged(draft) -> save(before, draft)
        }
    }

    private fun create(draft: Draft) = app.scope.launch {
        when (val saved = app.phonebook.create(draft)) {
            is Saved.Done -> {
                val contact = contact(saved.contact) ?: return@launch
                app.store.record(contact, Deed.Created)
                if (stack.lastOrNull() !is Screen.WriteNote) openCard(contact.id)
                undo = Undo("${contact.firstName} added") {
                    stack.removeAll { it == Screen.Card(contact.id) }
                    app.people.delete(contact) {}
                    app.people.finishDeleting()
                }
            }
            Saved.Refused -> refused = Refused(null, draft)
        }
    }

    private fun save(before: Contact, draft: Draft) = app.scope.launch {
        val oldPhoto = if (draft.photo is PhotoChange.Keep) null else app.phonebook.photo(before)
        when (val saved = app.phonebook.save(before, draft)) {
            is Saved.Done -> {
                val now = contact(saved.contact) ?: return@launch
                app.store.record(now, Deed.Edited)
                undo = Undo("Saved") { restore(before, now.id, draft.photo, oldPhoto) }
            }
            Saved.Refused -> refused = Refused(before, draft)
        }
    }

    private fun restore(before: Contact, id: Long, change: PhotoChange, oldPhoto: ByteArray?) {
        app.scope.launch {
            val now = contact(id) ?: return@launch
            val rows = now.details.mapNotNull { (it.source as? Source.Row)?.id }.toSet()
            // What the edit removed has to be written again.
            val details = before.details.map { detail ->
                if ((detail.source as? Source.Row)?.id in rows) detail else detail.copy(source = Source.New)
            }
            val photo = when {
                change is PhotoChange.Keep -> PhotoChange.Keep
                oldPhoto == null -> PhotoChange.Remove
                else -> PhotoChange.Set(oldPhoto)
            }
            app.phonebook.save(now, Draft(before.name, details, photo))
        }
    }

    /** As Android has it now, which may be ahead of the screens. */
    private fun contact(id: Long): Contact? = app.phonebook.contacts.value?.find { it.id == id }

    fun delete(person: Person) {
        stack.removeAll { it == Screen.Card(person.id) }
        app.people.delete(person.contact) { refused = Refused(person.contact, Draft(person.contact.name, person.contact.details)) }
        val notes = if (person.notes.isEmpty()) "" else " and ${counted(person.notes.size, "note")}"
        undo = Undo("${person.contact.firstName}$notes deleted") { app.people.keep(person.contact) }
    }

    /** Returns whether it worked, so the star can go back if not. */
    suspend fun star(contact: Contact, starred: Boolean): Boolean {
        val done = app.phonebook.star(contact, starred)
        if (!done) refused = Refused(contact, Draft(contact.name, contact.details), onCard = true)
        return done
    }

    // endregion
    // region Photos from a file

    fun addPhotos(photos: List<FoundPhoto>) = app.scope.launch {
        val added = app.photos.add(photos)
        stack.remove(Screen.Photos)
        if (added.isEmpty()) {
            val contact = photos.first().person.contact
            refused = Refused(contact, Draft(contact.name, contact.details), onCard = true)
        } else {
            undo = Undo("${counted(added.size, "photo")} added") { app.scope.launch { app.phonebook.removePhotos(added) } }
        }
    }

    /** Takes the missing photos from cards that are being looked at. */
    fun photosFrom(cards: List<ReceivedCard>) {
        app.photos.look(cards)
        looking = null
        open(Screen.Photos)
    }

    // endregion
    // region Duplicates

    /** Makes one contact of each group. The first of a group gives the name. */
    fun join(groups: List<List<Person>>) = app.scope.launch {
        val done = app.people.join(groups.map { it.map(Person::contact) })
        if (done == null) {
            val contact = groups.first().first().contact
            refused = Refused(contact, Draft(contact.name, contact.details), onCard = true)
            return@launch
        }
        done.joined.forEach { one ->
            stack.replaceAll { if (it is Screen.Card && it.contact in one.before) Screen.Card(one.contact) else it }
        }
        val only = done.joined.singleOrNull()?.let { contact(it.contact) }
        undo = Undo(if (only != null) "${only.firstName} is one contact now" else "${done.joined.size} people joined", done.undo)
    }

    fun takeApart(contact: Contact) = app.scope.launch {
        val done = app.people.takeApart(contact)
        if (done == null) {
            refused = Refused(contact, Draft(contact.name, contact.details), onCard = true)
            return@launch
        }
        if (done.contacts.none { it.id == contact.id }) {
            stack.replaceAll { if (it == Screen.Card(contact.id)) Screen.Card(done.contacts.first().id) else it }
        }
        undo = Undo("Now ${done.contacts.size} contacts", done.undo)
    }

    fun keepApart(people: List<Person>) {
        val contacts = people.map { it.contact }
        app.store.keepApart(contacts)
        undo = Undo("Kept apart") { app.store.keepApart(contacts, apart = false) }
    }

    fun hideTwins() {
        app.settings.update { it.copy(twinsHidden = true) }
        undo = Undo("Duplicates are in the settings") { app.settings.update { it.copy(twinsHidden = false) } }
    }

    // endregion
    // region Notes

    fun writeNote() = open(Screen.WriteNote(Store.newId()))

    /** Saves a note from Android's storage there. If that is not allowed the text is kept as the private note [own]. */
    fun changeOpenNote(contact: Contact, note: OpenNote, text: String, own: Long, onOwn: () -> Unit) = app.scope.launch {
        if (app.phonebook.changeOpenNote(note, text)) return@launch
        app.store.putNote(own, contact, text, LocalDate.now())
        onOwn()
        undo = Undo("Saved as a private note. The old one can't be changed here")
    }

    fun deleteOpenNote(contact: Contact, note: OpenNote) = app.scope.launch {
        if (app.phonebook.deleteOpenNote(note)) {
            undo = Undo("Note deleted") { app.scope.launch { app.phonebook.restoreOpenNote(note) } }
        } else {
            refused = Refused(contact, Draft(contact.name, contact.details), onCard = true)
        }
    }

    fun deleteNote(note: Note) {
        app.store.deleteNote(note.id)
        undo = Undo("Note deleted") { app.store.restore(note) }
    }

    // endregion

    fun greeted(upcoming: Upcoming) {
        val (contact, date) = upcoming
        app.store.mark(contact, date.year, Stage.Done)
        app.store.record(contact, Deed.Greeted)
        app.reminders.dismiss(contact.id)
        undo = Undo("Done for ${date.year}") { app.store.unmark(contact, date.year, Stage.Done) }
    }

    // region Cards coming in

    fun lookAtWaiting() {
        app.store.waiting.value.firstOrNull()?.let(::lookAt)
    }

    fun lookAt(waiting: Waiting) {
        looking = Looking(readCards(waiting.content), waiting.from, waiting)
    }

    /** Returns whether there was a card in it. */
    fun lookAt(cards: List<ReceivedCard>): Boolean {
        if (cards.isEmpty()) return false
        looking = Looking(cards, null, null)
        return true
    }

    /** Adds [card] to someone already known. */
    fun add(card: ReceivedCard, to: Person) = app.scope.launch {
        val waiting = looking?.waiting
        looking = null
        val before = to.contact
        when (val saved = app.phonebook.save(before, before.with(card))) {
            is Saved.Done -> {
                // Only now, so a card that could not be saved is still there.
                waiting?.let(app.store::drop)
                val now = contact(saved.contact) ?: return@launch
                keepNotes(card, now)
                app.store.record(now, Deed.Received)
                openCard(now.id)
                undo = Undo("Added to ${now.firstName}")
            }
            Saved.Refused -> refused = Refused(before, before.with(card))
        }
    }

    fun add(cards: List<ReceivedCard>) = app.scope.launch {
        val waiting = looking?.waiting
        looking = null
        val drafts = cards.map { it.draft() }
        // A whole address book takes a while.
        if (cards.size > 50) undo = Undo("Adding ${counted(cards.size, "contact")}…")
        val saved = app.phonebook.createAll(drafts)
        val added = saved.mapNotNull { (it as? Saved.Done)?.contact?.let(::contact) }
        saved.forEachIndexed { index, one ->
            val contact = (one as? Saved.Done)?.contact?.let(::contact) ?: return@forEachIndexed
            keepNotes(cards[index], contact)
        }
        if (added.size == cards.size) waiting?.let(app.store::drop)
        when {
            added.isEmpty() -> refused = Refused(null, drafts.first())
            added.size == 1 -> {
                app.store.record(added[0], Deed.Received)
                openCard(added[0].id)
                undo = Undo("${added[0].firstName} added")
            }
            else -> undo = Undo("${counted(added.size, "contact")} added")
        }
    }

    /** Notes on a card go where the user's own notes are, not where other apps can read them. */
    private fun keepNotes(card: ReceivedCard, contact: Contact) {
        // The same card may well be sent twice.
        val known = everyone.value.byId[contact.id]?.let { person -> person.notes.map { it.text } + person.contact.openNotes.map { it.text } }.orEmpty()
        card.notes.filter { it !in known }.forEach { app.store.putNote(Store.newId(), contact, it, LocalDate.now()) }
    }

    /** Clears the card that was being looked at. */
    fun done() {
        looking?.waiting?.let(app.store::drop)
        looking = null
    }

    // endregion
}
