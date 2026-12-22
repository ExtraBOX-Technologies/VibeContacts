package tech.extrabox.vibecontacts.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.extrabox.vibecontacts.app
import tech.extrabox.vibecontacts.data.Contact
import tech.extrabox.vibecontacts.data.Everyone
import tech.extrabox.vibecontacts.data.Found
import tech.extrabox.vibecontacts.data.People
import tech.extrabox.vibecontacts.data.Person
import tech.extrabox.vibecontacts.data.SearchIndex
import tech.extrabox.vibecontacts.data.plain

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ContactsScreen(model: AppViewModel) {
    val everyone by model.everyone.collectAsStateWithLifecycle()
    val settings by model.settings.collectAsStateWithLifecycle()
    if (!everyone.loaded) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    if (everyone.people.isEmpty()) {
        EmptyState(
            Icons.Rounded.People,
            "No contacts to show",
            "Add someone with the button below. If this phone has contacts already, check what VibeContacts is allowed to see: " +
                "on GrapheneOS, Contact Scopes starts out empty.",
        )
        return
    }
    val groups = remember(everyone, settings.lastNameFirst) {
        everyone.people.groupBy { People.initial(it.contact, settings.lastNameFirst) }
    }
    val twins by LocalContext.current.app.people.twins.collectAsStateWithLifecycle()
    val favourites = remember(everyone) { everyone.people.filter { it.contact.starred } }
    val state = rememberLazyListState()
    val me = everyone.byLink[settings.me]
    Row(Modifier.fillMaxSize().screenInsetsTop()) {
        LazyColumn(
            Modifier.weight(1f).fillMaxHeight(),
            state = state,
            contentPadding = PaddingValues(top = 14.dp, bottom = 130.dp),
        ) {
            item(key = "head") {
                Column(Modifier.padding(start = 16.dp, end = 4.dp)) {
                    Text("Contacts", style = MaterialTheme.typography.displaySmall)
                    SearchPill(Modifier.padding(top = 14.dp, bottom = 6.dp)) { model.open(Screen.Search) }
                }
            }
            item(key = "me") {
                if (me != null) PersonRow(me.contact, "Your card", onClick = { model.openCard(me.id) })
            }
            item(key = "favourites") {
                if (favourites.isNotEmpty()) Favourites(favourites) { model.openCard(it.id) }
            }
            item(key = "twins") {
                val count = twins?.size ?: 0
                if (count > 0 && !settings.twinsHidden) {
                    ListRow(
                        "${counted(count, "person", "people")} may be in here twice",
                        icon = Icons.Rounded.People,
                        onClick = { model.open(Screen.Twins) },
                    ) {
                        IconButton(model::hideTwins, Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.Clear, "Hide", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            groups.forEach { (letter, people) ->
                stickyHeader(key = "letter $letter") {
                    Text(
                        "$letter",
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(horizontal = 18.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                items(people, key = { it.id }, contentType = { "person" }) { person ->
                    PersonRow(
                        person.contact,
                        person.how,
                        title = { PersonName(person.contact, settings.lastNameFirst) },
                        onClick = { model.openCard(person.id) },
                    )
                }
            }
        }
        val scope = rememberCoroutineScope()
        LetterStrip(if (favourites.isEmpty()) groups.keys.toList() else listOf(STAR) + groups.keys) { letter ->
            // The four items on top, then a heading and its people for each letter before this one.
            val index = if (letter == STAR) 0 else 4 + groups.entries.takeWhile { it.key != letter }.sumOf { it.value.size + 1 }
            scope.launch { state.scrollToItem(index) }
        }
    }
}

private const val STAR = '★'

/** The favourites, all of them in sight: faces where there is a photo, and names. They keep their place among the letters as well. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Favourites(people: List<Person>, onClick: (Person) -> Unit) {
    val names = remember(people) { People.shortNames(people) }
    val (faces, others) = remember(people) { people.partition { it.contact.photo != null } }
    Column(Modifier.padding(top = 6.dp, bottom = 8.dp)) {
        Text(
            "Favourites",
            Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        if (faces.isNotEmpty()) {
            BoxWithConstraints(Modifier.padding(start = 8.dp)) {
                val columns = (maxWidth / 86.dp).toInt().coerceAtLeast(3)
                Column {
                    faces.chunked(columns).forEach { row ->
                        Row {
                            row.forEach { person ->
                                FavouriteFace(person, names.getValue(person.id), Modifier.weight(1f)) { onClick(person) }
                            }
                            // The last row keeps the width of the others.
                            if (row.size < columns) Spacer(Modifier.weight((columns - row.size).toFloat()))
                        }
                    }
                }
            }
        }
        FlowRow(
            Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            others.forEach { person ->
                Surface(
                    onClick = { onClick(person) },
                    modifier = Modifier.semantics { contentDescription = person.title },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        names.getValue(person.id),
                        Modifier.padding(horizontal = 18.dp, vertical = 14.dp).clearAndSetSemantics { },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun FavouriteFace(person: Person, name: String, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick).semantics { contentDescription = person.title }) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp).clearAndSetSemantics { },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Face(person.contact, size = 62.dp)
            Text(name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Modifier.screenInsetsTop(): Modifier = topBarInsets()

/** The part of the name that decides the order stands out, as in a phone book. */
@Composable
private fun PersonName(contact: Contact, lastNameFirst: Boolean) {
    val key = if (lastNameFirst) contact.name.last.ifBlank { contact.name.first } else contact.name.first.ifBlank { contact.name.last }
    val title = contact.title
    val at = if (key.isBlank()) -1 else if (lastNameFirst) title.lastIndexOf(key) else title.indexOf(key)
    Text(
        buildAnnotatedString {
            if (at < 0) {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(title) }
            } else {
                append(title.substring(0, at))
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(key) }
                append(title.substring(at + key.length))
            }
        },
        style = MaterialTheme.typography.bodyLarge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Letters down the side. Slide over them to jump. */
@Composable
private fun LetterStrip(letters: List<Char>, onLetter: (Char) -> Unit) {
    if (letters.size < 6) return
    val haptic = LocalHapticFeedback.current
    Box(Modifier.fillMaxHeight().padding(bottom = 96.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .width(26.dp)
                .heightIn(max = (letters.size * 22).dp)
                .fillMaxHeight()
                // Reading the list aloud is served better by its headings.
                .clearAndSetSemantics { }
                .pointerInput(letters) {
                    awaitEachGesture {
                        var last: Char? = null
                        fun at(y: Float) {
                            val letter = letters[(y / size.height * letters.size).toInt().coerceIn(letters.indices)]
                            if (letter == last) return
                            last = letter
                            haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                            onLetter(letter)
                        }
                        val down = awaitFirstDown()
                        down.consume()
                        at(down.position.y)
                        while (true) {
                            val change = awaitPointerEvent().changes.find { it.id == down.id } ?: break
                            if (!change.pressed) break
                            change.consume()
                            at(change.position.y)
                        }
                    }
                },
            verticalArrangement = Arrangement.SpaceEvenly,
        ) {
            letters.forEach {
                Text(
                    "$it",
                    Modifier.weight(1f).fillMaxWidth(),
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** What [query] finds, worked out away from the screen. Null while there is nothing yet. */
@Composable
private fun found(everyone: Everyone, query: String): List<Found>? {
    val index by produceState<SearchIndex?>(null, everyone) { value = withContext(Dispatchers.Default) { SearchIndex(everyone.people) } }
    val found by produceState<List<Found>?>(null, index, query) {
        value = index?.let { withContext(Dispatchers.Default) { it.find(query) } }
    }
    return found
}

@Composable
fun SearchScreen(model: AppViewModel) {
    val everyone by model.everyone.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val query = model.searchText
    val found = found(everyone, query)
    LaunchedEffect(Unit) { if (model.searchText.isEmpty()) focus.requestFocus() }
    Column(Modifier.fillMaxSize().screenInsets()) {
        Row(Modifier.padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({
                model.searchText = ""
                model.back()
            }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            SearchField(query, { model.searchText = it }, Modifier.weight(1f).focusRequester(focus)) { focusManager.clearFocus() }
        }
        when {
            query.isBlank() -> {
                val recent = remember(everyone) { everyone.activity.mapNotNull { everyone.byLink[it.link] }.distinctBy { it.id }.take(6) }
                if (recent.isEmpty()) {
                    Hint("Try a name, where you met, a town, a company, or a word from a note.", Modifier.padding(horizontal = 24.dp, vertical = 12.dp))
                } else {
                    Text("Recent", Modifier.padding(horizontal = 18.dp, vertical = 8.dp), style = MaterialTheme.typography.titleMedium)
                    recent.forEach { PersonRow(it.contact, it.how, onClick = { model.openCard(it.id) }) }
                }
            }
            found?.isEmpty() == true -> EmptyState(Icons.Rounded.Search, "Nobody found", "Try part of a name, a place, a job, or a word from a note.")
            else -> LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                items(found.orEmpty(), key = { it.person.id }) { FoundRow(it, query) { model.openCard(it.person.id) } }
            }
        }
    }
}

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, hint: String = SEARCH_HINT, onSearch: () -> Unit) {
    TextField(
        value,
        onChange,
        modifier,
        placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingIcon = {
            if (value.isNotEmpty()) IconButton({ onChange("") }) { Icon(Icons.Rounded.Clear, "Clear") }
        },
        singleLine = true,
        shape = CircleShape,
        colors = boxColors(),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, capitalization = KeyboardCapitalization.None),
        keyboardActions = KeyboardActions { onSearch() },
    )
}

/** Someone found, with the words that matched if it was not the name. */
@Composable
private fun FoundRow(found: Found, query: String, onClick: () -> Unit) {
    val person = found.person
    Column {
        PersonRow(person.contact, if (found.words == null) person.how else null, onClick = onClick, title = {
            Text(person.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (found.words != null) {
                Text(
                    buildAnnotatedString {
                        append("${found.where}: ")
                        append(found.words)
                        val start = "${found.where}: ".length
                        val words = plain(found.words)
                        // Accents taken away can make the text shorter. Then nothing is marked rather than the wrong part.
                        if (words.length == found.words.length) {
                            plain(query).split(' ').filter(String::isNotBlank).forEach { term ->
                                val at = words.indexOf(term)
                                if (at >= 0) {
                                    addStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary), start + at, start + at + term.length)
                                }
                            }
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        })
    }
}

/** Finds one person, for a note, a number or the user's own card. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonPicker(everyone: Everyone, title: String, onClose: () -> Unit, onNew: (() -> Unit)? = null, onPick: (Person) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val found = found(everyone, query)
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxHeight(0.9f)) {
            Text(title, Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp), style = MaterialTheme.typography.titleLarge, maxLines = 2)
            SearchField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 6.dp)) {}
            LazyColumn {
                if (onNew != null) item { ListRow("New contact", icon = Icons.Rounded.PersonAdd, onClick = onNew) }
                if (query.isBlank()) {
                    items(everyone.people, key = { it.id }) { person -> PersonRow(person.contact, person.how, onClick = { onPick(person) }) }
                } else {
                    items(found.orEmpty(), key = { it.person.id }) { one -> FoundRow(one, query) { onPick(one.person) } }
                }
            }
        }
    }
}
