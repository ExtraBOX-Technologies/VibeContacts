package tech.extrabox.vibecontacts.ui

import android.content.ClipData
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Message
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import kotlinx.coroutines.launch
import tech.extrabox.vibecontacts.app
import tech.extrabox.vibecontacts.data.Birthday
import tech.extrabox.vibecontacts.data.Contact
import tech.extrabox.vibecontacts.data.Deed
import tech.extrabox.vibecontacts.data.Detail
import tech.extrabox.vibecontacts.data.Kind
import tech.extrabox.vibecontacts.data.Note
import tech.extrabox.vibecontacts.data.OpenNote
import tech.extrabox.vibecontacts.data.Person
import tech.extrabox.vibecontacts.data.Store
import tech.extrabox.vibecontacts.data.daysAway

/** Someone's card: who they are, then the notes, then the details there are. */
@Composable
fun CardScreen(model: AppViewModel, id: Long) {
    val everyone by model.everyone.collectAsStateWithLifecycle()
    val settings by model.settings.collectAsStateWithLifecycle()
    var last by remember { mutableStateOf<Person?>(null) }
    everyone.byId[id]?.let { last = it }
    // Stays put while a deleted card fades away.
    val person = last
    if (person == null) {
        if (everyone.loaded) {
            Column(Modifier.screenInsets()) {
                TopBar("", model::back)
                Hint("This contact is no longer here.", Modifier.padding(24.dp))
            }
        }
        return
    }
    val contact = person.contact
    val isMe = everyone.byLink[settings.me]?.id == id

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).screenInsets().imePadding().padding(bottom = 90.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp).padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(model::back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Box(Modifier.weight(1f))
            Star(model, contact)
            TextButton({ model.edit(contact) }) { Text("Edit") }
            CardMenu(model, person, isMe)
        }
        Column(Modifier.padding(horizontal = 16.dp)) {
            Head(model, person)
            Actions(model, contact)
            Notes(model, person)
            Details(model, contact)
        }
    }
    TopFade(below = 0.dp)
}

@Composable
private fun Actions(model: AppViewModel, contact: Contact) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val even = Modifier.weight(1f)
        val phone = contact.main(Kind.Phone) != null
        LabeledAction(Icons.AutoMirrored.Rounded.Message, "Message", { act(context, contact, Deed.Message) }, even, phone)
        LabeledAction(Icons.Rounded.Call, "Call", { act(context, contact, Deed.Call) }, even, phone)
        LabeledAction(Icons.Rounded.Mail, "Mail", { act(context, contact, Deed.Mail) }, even, contact.main(Kind.Email) != null)
        LabeledAction(Icons.Rounded.WifiTethering, "Send", { model.sharing = contact.id }, even)
    }
}

/** Fills at once. Android's contacts take a moment longer. */
@Composable
private fun Star(model: AppViewModel, contact: Contact) {
    val app = LocalContext.current.app
    var starred by remember(contact.id, contact.starred) { mutableStateOf(contact.starred) }
    IconToggleButton(starred, { now ->
        starred = now
        app.scope.launch { if (!model.star(contact, now)) starred = !now }
    }) {
        Icon(
            if (starred) Icons.Rounded.Star else Icons.Rounded.StarBorder,
            "Favourite",
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun CardMenu(model: AppViewModel, person: Person, isMe: Boolean) {
    val app = LocalContext.current.app
    var open by remember { mutableStateOf(false) }
    var joining by rememberSaveable { mutableStateOf(false) }
    if (joining) {
        val everyone by model.everyone.collectAsStateWithLifecycle()
        val others = remember(everyone, person.id) { everyone.copy(people = everyone.people.filter { it.id != person.id }) }
        PersonPicker(others, "Who is ${person.contact.firstName} too?", onClose = { joining = false }) { other ->
            joining = false
            model.join(listOf(listOf(person, other)))
        }
    }
    Box {
        IconButton({ open = true }) { Icon(Icons.Rounded.MoreVert, "More") }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text(if (isMe) "This isn't me" else "This is me") }, {
                open = false
                if (isMe) {
                    app.settings.update { it.copy(me = 0) }
                } else {
                    app.store.withLink(person.contact) { link -> app.settings.update { it.copy(me = link) } }
                    model.undo = Undo("This is your card now")
                }
            })
            DropdownMenuItem({ Text("Join with…") }, {
                open = false
                joining = true
            })
            if (person.contact.joined) {
                DropdownMenuItem({ Text("Separate") }, {
                    open = false
                    model.takeApart(person.contact)
                })
            }
            DropdownMenuItem({ Text("Delete contact", color = MaterialTheme.colorScheme.error) }, {
                open = false
                model.delete(person)
            })
        }
    }
}

@Composable
private fun Head(model: AppViewModel, person: Person) {
    val app = LocalContext.current.app
    val contact = person.contact
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (contact.photo == null) AddPhoto(onClick = rememberPhotoPicker(model) { model.setPhoto(contact, it) }) else Face(contact, size = 104.dp)
        Text(
            contact.title,
            Modifier.padding(top = if (contact.photo == null) 2.dp else 12.dp),
            style = MaterialTheme.typography.displaySmall,
            textAlign = TextAlign.Center,
        )
        val nickname = contact.of(Kind.Nickname).firstOrNull()?.value?.takeIf { it != contact.title }
        val work = contact.of(Kind.Work).firstOrNull()?.text
        listOfNotNull(nickname?.let { "“$it”" }, work).takeIf { it.isNotEmpty() }?.let {
            Hint(it.joinToString("  ·  "), Modifier.padding(top = 2.dp))
        }
        var how by rememberSaveable(person.id) { mutableStateOf(person.how) }
        SavesItself(how) { app.store.setHow(contact, it) }
        var stored by remember(person.id) { mutableStateOf(person.how) }
        // Joining changes the line from outside. What the user is typing comes first.
        LaunchedEffect(person.how) {
            if (how.trim() == stored) how = person.how
            stored = person.how
        }
        OpenField(
            how,
            { how = it.take(120) },
            "How do you know them?",
            Modifier.fillMaxWidth().padding(top = 8.dp, start = 24.dp, end = 24.dp),
            style = MaterialTheme.typography.titleMedium.copy(textAlign = TextAlign.Center),
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions { focus.clearFocus() },
        )
    }
}

@Composable
private fun Notes(model: AppViewModel, person: Person) {
    val contact = person.contact
    // The note being written: a new one, or one that was tapped.
    var writing by rememberSaveable(person.id) { mutableStateOf<Long?>(null) }
    // The same for a note in Android's own storage.
    var changing by rememberSaveable(person.id) { mutableStateOf<Long?>(null) }
    val old = remember(writing) { person.notes.find { it.id == writing } }
    SectionTitle("Notes") {
        Icon(Icons.Rounded.Lock, "Only in this app", Modifier.size(16.dp), MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Card(Modifier.animateContentSize()) {
        val now = writing
        if (now != null && old == null) {
            NoteEditor(model, contact, null, now) { writing = null }
        } else {
            ListRow("Add a note", icon = Icons.Rounded.EditNote, onClick = { writing = Store.newId() })
        }
        // The one being written is above, not also in the list.
        person.notes.filter { it.id != writing || old != null }.forEach { note ->
            Line()
            if (note.id == writing) {
                NoteEditor(model, contact, old, note.id) { writing = null }
            } else {
                NoteRow(note) { writing = note.id }
            }
        }
        contact.openNotes.forEach { note ->
            Line()
            if (note.row == changing) {
                OpenNoteEditor(model, contact, note) { changing = null }
            } else {
                OpenNoteRow(model, contact, note) { changing = note.row }
            }
        }
    }
}

@Composable
private fun Line() = HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

@Composable
private fun NoteRow(note: Note, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Change", onClick = onClick).padding(horizontal = 18.dp, vertical = 13.dp)) {
        Text(note.text, style = MaterialTheme.typography.bodyLarge)
        Text(
            dayName(LocalDate.ofEpochDay(note.day)),
            Modifier.padding(top = 3.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A note from Android's own storage. Says who can read it, and offers to change that. */
@Composable
private fun OpenNoteRow(model: AppViewModel, contact: Contact, note: OpenNote, onClick: () -> Unit) {
    val app = LocalContext.current.app
    Column(
        Modifier.fillMaxWidth().clickable(onClickLabel = "Change", onClick = onClick).padding(start = 18.dp, end = 18.dp, top = 13.dp, bottom = 4.dp),
    ) {
        Text(note.text, style = MaterialTheme.typography.bodyLarge)
        Row(verticalAlignment = Alignment.CenterVertically) {
            OpenToOthers(Modifier.weight(1f))
            TextButton({
                app.scope.launch {
                    model.undo = Undo(if (app.people.makePrivate(contact, note)) "Now only in this app" else "Copied here. Android didn't let the original be removed")
                }
            }) { Text("Make private") }
        }
    }
}

@Composable
private fun Details(model: AppViewModel, contact: Contact) {
    // Work and nickname are under the name already.
    val shown = contact.details.filter { it.kind != Kind.Work && it.kind != Kind.Nickname }
    if (shown.isNotEmpty()) {
        SectionTitle("Details")
        Card {
            shown.forEachIndexed { index, detail ->
                if (index > 0) Line()
                DetailRow(contact, detail)
            }
        }
    }
    TextButton({ model.edit(contact) }, Modifier.padding(top = 8.dp)) {
        Icon(Icons.Rounded.Add, null, Modifier.size(20.dp))
        Text(if (shown.isEmpty()) "Add a number, birthday or address" else "Add more details", Modifier.padding(start = 8.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DetailRow(contact: Contact, detail: Detail) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(
                onLongClickLabel = "Copy",
                onLongClick = {
                    scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(detail.labelText, detail.shown))) }
                },
            ) { open(context, contact, detail) }
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(detail.labelText, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                detail.shown,
                style = MaterialTheme.typography.bodyLarge,
                color = if (detail.canOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
        }
        if (detail.kind == Kind.Phone) {
            IconButton({ act(context, contact, Deed.Message, detail) }) {
                Icon(Icons.AutoMirrored.Rounded.Message, "Message", tint = MaterialTheme.colorScheme.primary)
            }
        }
        if (detail.kind == Kind.Birthday) {
            Birthday.parse(detail.value)?.let { birthday ->
                val today = LocalDate.now()
                val next = birthday.next(today)
                val days = (next.toEpochDay() - today.toEpochDay()).toInt()
                Text(
                    listOfNotNull(birthday.age(next)?.let { "Turns $it" }, if (days <= 60) daysAway(days).lowercase() else null).joinToString(" "),
                    Modifier.width(130.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}
