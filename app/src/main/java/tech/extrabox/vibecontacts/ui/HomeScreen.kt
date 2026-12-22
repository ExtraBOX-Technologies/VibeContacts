package tech.extrabox.vibecontacts.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Cake
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import kotlinx.coroutines.launch
import tech.extrabox.vibecontacts.app
import tech.extrabox.vibecontacts.data.Activity
import tech.extrabox.vibecontacts.data.Deed
import tech.extrabox.vibecontacts.data.Everyone
import tech.extrabox.vibecontacts.data.Kind
import tech.extrabox.vibecontacts.data.Stage
import tech.extrabox.vibecontacts.data.TWO_WEEKS
import tech.extrabox.vibecontacts.data.Upcoming
import tech.extrabox.vibecontacts.data.daysAway
import tech.extrabox.vibecontacts.data.lately
import tech.extrabox.vibecontacts.data.upcoming

/** Birthdays first, then search, then what was done lately. */
@Composable
fun HomeScreen(model: AppViewModel) {
    val everyone by model.everyone.collectAsStateWithLifecycle()
    val today = rememberOnResume { LocalDate.now() }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .screenInsets()
            .padding(horizontal = 16.dp)
            .padding(top = 14.dp, bottom = 104.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(FULL_DAY.format(today), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text("Birthdays", style = MaterialTheme.typography.displaySmall)
            }
            IconButton({ model.open(Screen.Settings) }) { Icon(Icons.Rounded.Settings, "Settings") }
        }
        if (!everyone.loaded) return@Column
        Birthdays(model, everyone, today)
        SearchPill(Modifier.padding(top = 18.dp)) { model.open(Screen.Search) }
        LooseNotes(model, everyone)
        val lately = remember(everyone) { lately(everyone.activity.filter { it.link in everyone.byLink }).take(SHOWN) }
        SectionTitle("Activity") {
            if (everyone.activity.size > lately.size) TextButton({ model.open(Screen.Activity) }) { Text("Show all") }
        }
        if (lately.isEmpty()) {
            Hint("People you look at, call or write a note about here show up in this place, so it's easy to go back to them.")
        } else {
            Card { lately.forEach { ActivityRow(model, everyone, it) } }
        }
    }
    TopFade()
}

@Composable
private fun Birthdays(model: AppViewModel, everyone: Everyone, today: LocalDate) {
    val contacts = remember(everyone) { everyone.people.map { it.contact } }
    val coming = remember(contacts, today) { upcoming(contacts, today) }
    Card(Modifier.padding(top = 14.dp)) {
        if (coming.isEmpty()) {
            val next = remember(contacts, today) { upcoming(contacts, today, days = 366).firstOrNull() }
            if (next == null) {
                ListRow("No birthdays yet", icon = Icons.Rounded.Cake, detail = "Add a birthday to someone's card and it shows up here two weeks ahead.")
            } else {
                ListRow("Nobody in the next $TWO_WEEKS days", icon = Icons.Rounded.Cake, detail = "Next is ${next.contact.title}, ${shortDay(next.date)}.") {}
            }
        } else {
            Column(Modifier.padding(vertical = 6.dp)) {
                coming.forEach { BirthdayRow(model, everyone, it) }
            }
        }
        if (coming.isNotEmpty() || contacts.any { it.birthday != null }) RemindOffer(model)
    }
}

@Composable
private fun BirthdayRow(model: AppViewModel, everyone: Everyone, upcoming: Upcoming) {
    val context = LocalContext.current
    val (contact, date, days, age) = upcoming
    val person = everyone.byId[contact.id] ?: return
    val done = Stage.Done in everyone.stages(person, date.year)
    val turns = age?.let { "turns $it" }
    val detail = if (days <= 1) listOfNotNull(turns?.replaceFirstChar(Char::uppercase), person.how.ifBlank { null }) else listOfNotNull(shortDay(date), turns)
    Column {
        PersonRow(contact, detail.joinToString("  ·  ").ifEmpty { shortDay(date) }, onClick = { model.openCard(contact.id) }) {
            if (done) {
                Icon(Icons.Rounded.CheckCircle, "Done", tint = MaterialTheme.colorScheme.primary)
            } else {
                Text(
                    daysAway(days),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (days <= 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // Only on the day itself, when there is something to do.
        if (days == 0 && !done) {
            Row(Modifier.padding(start = 18.dp, end = 16.dp, top = 2.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (contact.main(Kind.Phone) != null) {
                    Button({ act(context, contact, Deed.Call) }) {
                        Icon(Icons.Rounded.Call, null, Modifier.size(18.dp))
                        Text("Call", Modifier.padding(start = 8.dp))
                    }
                    FilledTonalButton({ act(context, contact, Deed.Message) }) { Text("Message") }
                } else if (contact.main(Kind.Email) != null) {
                    Button({ act(context, contact, Deed.Mail) }) { Text("Mail") }
                }
                IconButton({ model.greeted(upcoming) }) { Icon(Icons.Rounded.Check, "Done") }
            }
        }
    }
}

/** Turns reminders on, asking Android for notifications if needed. */
@Composable
fun rememberRemindSwitch(): (Boolean) -> Unit {
    val context = LocalContext.current
    val app = context.app
    fun set(on: Boolean) {
        app.settings.update { it.copy(remind = on, remindAnswered = true) }
        app.reminders.plan()
        if (on) app.scope.launch { app.reminders.check() }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        set(granted)
        // Once refused for good, Android answers without showing anything.
        if (!granted) {
            context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
            )
        }
    }
    return { on ->
        val allowed = context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        if (on && !allowed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            set(on)
        }
    }
}

@Composable
private fun RemindOffer(model: AppViewModel) {
    val app = LocalContext.current.app
    val settings by model.settings.collectAsStateWithLifecycle()
    val remind = rememberRemindSwitch()
    if (settings.remind || settings.remindAnswered) return
    Column(Modifier.padding(start = 18.dp, end = 10.dp, top = 4.dp, bottom = 10.dp)) {
        Hint("Get a reminder ${counted(settings.remindDays, "day")} before, and on the day?")
        Row {
            TextButton({ remind(true) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(end = 12.dp)) { Text("Remind me") }
            TextButton({ app.settings.update { it.copy(remindAnswered = true) } }) { Text("No thanks") }
        }
    }
}

@Composable
fun SearchPill(modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(modifier.fillMaxWidth().clip(CircleShape).clickable(onClickLabel = "Search", onClick = onClick), CircleShape, MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(
            Modifier.padding(horizontal = 18.dp, vertical = 15.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(SEARCH_HINT, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

const val SEARCH_HINT = "Name, place, job or a note"

/** Notes written first, still waiting to hear who they are about. */
@Composable
private fun LooseNotes(model: AppViewModel, everyone: Everyone) {
    if (everyone.loose.isEmpty()) return
    SectionTitle("Who is this about?")
    Card {
        everyone.loose.take(SHOWN).forEach { note ->
            ListRow(
                note.text.lineSequence().first(),
                icon = Icons.AutoMirrored.Rounded.Notes,
                detail = dayName(LocalDate.ofEpochDay(note.day)),
                onClick = { model.open(Screen.WriteNote(note.id)) },
            )
        }
    }
}

@Composable
private fun ActivityRow(model: AppViewModel, everyone: Everyone, activity: Activity) {
    val person = everyone.byLink[activity.link] ?: return
    PersonRow(person.contact, "${activity.deed.words}  ·  ${ago(activity.time)}", onClick = { model.openCard(person.id) })
}

@Composable
fun ActivityScreen(model: AppViewModel) {
    val app = LocalContext.current.app
    val everyone by model.everyone.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().screenInsets()) {
        TopBar("Activity", model::back) {
            if (everyone.activity.isNotEmpty()) TextButton(app.store::clearActivity) { Text("Clear") }
        }
        androidx.compose.foundation.lazy.LazyColumn(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp),
        ) {
            item {
                Hint(
                    "Only what you do in this app. Calls and messages themselves are not looked at.",
                    Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp),
                )
            }
            items(everyone.activity.size, key = { everyone.activity[it].id }) { ActivityRow(model, everyone, everyone.activity[it]) }
        }
    }
}

@Composable
fun TopBar(title: String, onBack: () -> Unit, modifier: Modifier = Modifier, actions: @Composable () -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        actions()
    }
}

private const val SHOWN = 6
