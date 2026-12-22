package tech.extrabox.vibecontacts.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.People
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.extrabox.vibecontacts.app
import tech.extrabox.vibecontacts.data.Kind
import tech.extrabox.vibecontacts.data.Person
import tech.extrabox.vibecontacts.data.Twins

/** People who seem to be in the contacts more than once, for the user to decide. */
@Composable
fun TwinsScreen(model: AppViewModel) {
    val found by LocalContext.current.app.people.twins.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().screenInsets()) {
        TopBar("Duplicates", model::back)
        val all = found ?: return@Column
        if (all.isEmpty()) {
            EmptyState(Icons.Rounded.People, "No duplicates", "Everyone seems to be in your contacts once. To join two people yourself, open one of them and pick “Join with…” in the menu.")
            return@Column
        }
        val sure = all.filter { it.sure }
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 100.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item(key = "about") {
                Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Hint("Joined contacts show up as one person, with everything from both. Nothing is deleted.")
                    if (sure.size > 1) {
                        Button({ model.join(sure.map(Twins::people)) }, Modifier.fillMaxWidth()) { Text("Join the ${sure.size} sure ones") }
                    }
                }
            }
            items(all, key = { it.id }) { TwinsCard(model, it, Modifier.animateItem()) }
        }
    }
}

@Composable
private fun TwinsCard(model: AppViewModel, twins: Twins, modifier: Modifier) {
    Card(modifier) {
        Text(
            twins.words,
            Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 4.dp),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        twins.people.forEach { person -> PersonRow(person.contact, tells(person), detailLines = 3, onClick = { model.openCard(person.id) }) }
        Row(Modifier.padding(start = 18.dp, end = 12.dp, top = 2.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            FilledTonalButton({ model.join(listOf(twins.people)) }) { Text("Join") }
            TextButton({ model.keepApart(twins.people) }) { Text("Not the same") }
        }
    }
}

/** What helps to see whether this is the same person. */
private fun tells(person: Person): String {
    val details = person.contact.details.filter { it.kind in TELLING }.map { it.shown.lineSequence().first() }.distinct()
    val notes = if (person.notes.isEmpty()) null else counted(person.notes.size, "note")
    return (listOf(person.how).filter(String::isNotBlank) + details.take(4) + listOfNotNull(notes))
        // Short ones stay on one line.
        .joinToString("  ·  ") { if (it.length < 24) it.replace(' ', '\u00A0') else it }
        .ifEmpty { "Only a name" }
}

private val TELLING = setOf(Kind.Phone, Kind.Email, Kind.Work, Kind.Birthday, Kind.Address)
