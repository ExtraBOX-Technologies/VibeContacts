package tech.extrabox.vibecontacts.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import tech.extrabox.vibecontacts.app
import tech.extrabox.vibecontacts.data.Contact
import tech.extrabox.vibecontacts.data.Deed
import tech.extrabox.vibecontacts.data.Note
import tech.extrabox.vibecontacts.data.OpenNote
import tech.extrabox.vibecontacts.data.Store
import tech.extrabox.vibecontacts.data.suggest

/** Saves [value] shortly after it stops changing, and at once when the user leaves. */
@Composable
fun <T> SavesItself(value: T, pause: Long = PAUSE_MS, save: (T) -> Unit) {
    var saved by remember { mutableStateOf(value) }
    val now by rememberUpdatedState(value)
    val write by rememberUpdatedState(save)
    fun flush() {
        if (now == saved) return
        saved = now
        write(now)
    }
    LaunchedEffect(value) {
        delay(pause)
        flush()
    }
    // Android may end the app any time after it is put away.
    LifecycleStartEffect(Unit) { onStopOrDispose { flush() } }
}

/** The day a note is about. Tap to change it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayChip(day: LocalDate, onDay: (LocalDate) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    AssistChip({ choosing = true }, { Text(dayName(day)) }, leadingIcon = { Icon(Icons.Rounded.CalendarToday, "Date", Modifier.size(16.dp)) })
    if (choosing) {
        val state = rememberDatePickerState(initialSelectedDateMillis = TimeUnit.DAYS.toMillis(day.toEpochDay()))
        DatePickerDialog(
            onDismissRequest = { choosing = false },
            confirmButton = {
                TextButton({
                    choosing = false
                    state.selectedDateMillis?.let { onDay(LocalDate.ofEpochDay(TimeUnit.MILLISECONDS.toDays(it))) }
                }) { Text("OK") }
            },
        ) { DatePicker(state) }
    }
}

/** The note button on the dashboard: write first, say who it is about after. */
@Composable
fun WriteNoteScreen(model: AppViewModel, id: Long) {
    val app = LocalContext.current.app
    val everyone by model.everyone.collectAsStateWithLifecycle()
    val before = remember { everyone.loose.find { it.id == id } }
    var text by rememberSaveable { mutableStateOf(before?.text.orEmpty()) }
    var day by rememberSaveable { mutableLongStateOf(before?.day ?: LocalDate.now().toEpochDay()) }
    var about by rememberSaveable { mutableStateOf<Long?>(null) }
    var finding by rememberSaveable { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val person = about?.let { everyone.byId[it] }
    LaunchedEffect(Unit) { if (before == null) focus.requestFocus() }
    SavesItself(Triple(text, day, about)) { (text, day, _) ->
        app.store.putNote(id, person?.contact, text, LocalDate.ofEpochDay(day))
    }

    fun finish() {
        model.back()
        if (text.isBlank()) return
        if (person != null) {
            app.store.putNote(id, person.contact, text, LocalDate.ofEpochDay(day))
            app.store.record(person.contact, Deed.Noted)
            model.undo = Undo("Saved with ${person.contact.firstName}")
        } else {
            model.undo = Undo("Kept on Home until you know who it's about")
        }
    }
    androidx.activity.compose.BackHandler { finish() }

    Column(Modifier.fillMaxSize().screenInsets()) {
        TopBar("Note", ::finish) {
            if (before != null) {
                IconButton({
                    model.back()
                    model.deleteNote(before.copy(text = text, day = day))
                    text = ""
                }) { Icon(Icons.Rounded.Delete, "Delete note") }
            }
            TextButton(::finish) { Text("Done") }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            DayChip(LocalDate.ofEpochDay(day)) { day = it.toEpochDay() }
            OpenField(
                text,
                { text = it },
                "What do you want to remember?",
                Modifier.fillMaxWidth().padding(vertical = 10.dp).focusRequester(focus),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
        }
        if (text.isNotBlank()) {
            val suggested = remember(text, everyone) { suggest(text, everyone, count = 4) }
            Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) {
                Text("Who is it about?", style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (listOfNotNull(person) + suggested).distinctBy { it.id }.forEach { one ->
                        FilterChip(
                            selected = one.id == about,
                            onClick = { about = if (one.id == about) null else one.id },
                            label = { Text(one.title) },
                            leadingIcon = if (one.contact.photo == null) null else ({ Face(one.contact, size = 24.dp) }),
                        )
                    }
                    AssistChip({ finding = true }, { Text("Find someone") }, leadingIcon = { Icon(Icons.Rounded.Search, null, Modifier.size(18.dp)) })
                }
            }
        }
    }
    if (finding) {
        PersonPicker(everyone, "Who is it about?", onClose = { finding = false }) {
            about = it.id
            finding = false
        }
    }
}

/** A note being written on someone's card. It is saved while it is written. */
@Composable
fun NoteEditor(model: AppViewModel, contact: Contact, note: Note?, id: Long, onDone: () -> Unit) {
    val app = LocalContext.current.app
    var text by rememberSaveable(id) { mutableStateOf(note?.text.orEmpty()) }
    var day by rememberSaveable(id) { mutableLongStateOf(note?.day ?: LocalDate.now().toEpochDay()) }
    var deleted by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(id) { focus.requestFocus() }
    SavesItself(text to day) { (text, day) ->
        if (deleted) return@SavesItself
        app.store.putNote(id, contact, text, LocalDate.ofEpochDay(day))
    }
    DisposableEffect(id) {
        onDispose { if (note == null && text.isNotBlank() && !deleted) app.store.record(contact, Deed.Noted) }
    }
    Column(Modifier.padding(start = 18.dp, end = 10.dp, top = 14.dp, bottom = 6.dp)) {
        OpenField(
            text,
            { text = it },
            "Where you met, what you talked about, what to ask next time",
            Modifier.fillMaxWidth().padding(end = 8.dp).focusRequester(focus),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            DayChip(LocalDate.ofEpochDay(day)) { day = it.toEpochDay() }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                if (note != null) {
                    IconButton({
                        deleted = true
                        model.deleteNote(note)
                        onDone()
                    }) { Icon(Icons.Rounded.Delete, "Delete note", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                TextButton(onDone) { Text("Done") }
            }
        }
    }
}

/** Changes a note that is in Android's own storage. It stays there. */
@Composable
fun OpenNoteEditor(model: AppViewModel, contact: Contact, note: OpenNote, onDone: () -> Unit) {
    var text by rememberSaveable(note.row) { mutableStateOf(note.text) }
    // Where the text goes if Android does not let the note be changed.
    val own = rememberSaveable(note.row) { Store.newId() }
    var isOwn by rememberSaveable(note.row) { mutableStateOf(false) }
    val app = LocalContext.current.app
    var deleted by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(note.row) { focus.requestFocus() }
    // Every save makes Android's contacts sync and be read again, so not at every pause in typing.
    SavesItself(text, LONG_PAUSE_MS) { text ->
        when {
            // Emptied to write something new, perhaps. Only Done means the note can go.
            deleted || text.isBlank() -> Unit
            isOwn -> app.store.putNote(own, contact, text, LocalDate.now())
            else -> model.changeOpenNote(contact, note, text, own) { isOwn = true }
        }
    }
    fun delete() {
        deleted = true
        model.deleteOpenNote(contact, note)
        onDone()
    }
    Column(Modifier.padding(start = 18.dp, end = 10.dp, top = 14.dp, bottom = 6.dp)) {
        OpenField(
            text,
            { text = it },
            "Empty. Done deletes the note",
            Modifier.fillMaxWidth().padding(end = 8.dp).focusRequester(focus),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            OpenToOthers(Modifier.weight(1f))
            IconButton(::delete) { Icon(Icons.Rounded.Delete, "Delete note", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            TextButton({ if (text.isBlank()) delete() else onDone() }) { Text("Done") }
        }
    }
}

/** Says who can read a note from Android's storage. */
@Composable
fun OpenToOthers(modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.LockOpen, null, Modifier.size(14.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Other apps can read this one", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private const val PAUSE_MS = 400L
private const val LONG_PAUSE_MS = 2_000L
