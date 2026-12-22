package tech.extrabox.vibecontacts.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.extrabox.vibecontacts.BuildConfig
import tech.extrabox.vibecontacts.app
import tech.extrabox.vibecontacts.birthday.BirthdayWidget
import tech.extrabox.vibecontacts.data.Missing
import tech.extrabox.vibecontacts.nearby.Nearby
import tech.extrabox.vibecontacts.vcard.card
import tech.extrabox.vibecontacts.vcard.writeCards

@Composable
fun SettingsScreen(model: AppViewModel) {
    val app = LocalContext.current.app
    val settings by model.settings.collectAsStateWithLifecycle()
    val everyone by model.everyone.collectAsStateWithLifecycle()
    val trusted by app.store.trusted.collectAsStateWithLifecycle()
    val twins by app.people.twins.collectAsStateWithLifecycle()
    var naming by remember { mutableStateOf(false) }
    var pinning by remember { mutableStateOf(false) }
    val remind = rememberRemindSwitch()
    val askNearby = rememberNearbyPermission()
    val askNotices = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    Titled("Settings", model::back) {
        SectionTitle("Birthdays")
        Card {
            ListRow("Remind me", detail = "Before a birthday and on the day, until you tick it off.", onClick = { remind(!settings.remind) }) {
                Switch(settings.remind, { remind(it) })
            }
            if (settings.remind) {
                Choices("First reminder", listOf(1, 3, 7, 14), settings.remindDays, { counted(it, "day") + " before" }) { days ->
                    app.settings.update { it.copy(remindDays = days) }
                }
                Choices("At", listOf(7, 9, 12, 18), settings.remindHour, { "%d:00".format(it) }) { hour ->
                    app.settings.update { it.copy(remindHour = hour) }
                    app.reminders.plan()
                }
            }
            if (BirthdayWidget.canPlace(app)) {
                ListRow("Add the widget", detail = "Upcoming birthdays on your home screen.", onClick = { BirthdayWidget.place(app) })
            }
        }

        SectionTitle("Contacts")
        Card {
            val flip = { app.settings.update { it.copy(lastNameFirst = !it.lastNameFirst) } }
            ListRow("Sort by last name", detail = "Off, the list goes by first name.", onClick = flip) { Switch(settings.lastNameFirst, { flip() }) }
            ListRow(
                "Duplicates",
                detail = when (val count = twins?.size) {
                    null -> "People who are in your contacts twice"
                    0 -> "Nobody seems to be in here twice"
                    else -> "${counted(count, "person", "people")} may be in here twice"
                },
                onClick = { model.open(Screen.Twins) },
            )
            PhotosRow(model)
            ExportRow(model)
            if (everyone.missing.isNotEmpty()) {
                ListRow(
                    "Notes without a contact",
                    detail = "${counted(everyone.missing.size, "person", "people")} VibeContacts can't see right now",
                    onClick = { model.open(Screen.Missing) },
                )
            }
        }

        SectionTitle("Nearby")
        Card {
            ListRow("Name of this phone", detail = settings.deviceName, onClick = { naming = true })
            val always = {
                if (!settings.alwaysReady) {
                    if (!app.nearby.hasPermission()) askNearby()
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                        askNotices.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                app.settings.update { it.copy(alwaysReady = !it.alwaysReady) }
            }
            ListRow("Receive while closed", detail = "Shows a quiet notification and uses a little battery.", onClick = always) {
                Switch(settings.alwaysReady, { always() })
            }
            ListRow("PIN", detail = if (settings.pin.isEmpty()) "Off. Anyone nearby can ask to send." else "Senders have to enter it", onClick = { pinning = true })
            trusted.values.forEach { device ->
                ListRow(device.alias, detail = "Accepted without asking") {
                    TextButton({ app.store.distrust(device.fingerprint) }) { Text("Remove") }
                }
            }
        }
        Text(
            "VibeContacts ${BuildConfig.VERSION_NAME}. Works with LocalSend, an independent open-source project.",
            Modifier.padding(top = 24.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (naming) {
        EntryDialog("Name of this phone", settings.deviceName, "Save", { naming = false }) { name ->
            if (name.isNotBlank()) app.settings.update { it.copy(deviceName = name) }
            naming = false
        }
    }
    if (pinning) {
        EntryDialog("PIN", settings.pin, "Save", { pinning = false }, digits = true, hint = "Leave empty to turn it off") { pin ->
            app.settings.update { it.copy(pin = pin) }
            pinning = false
        }
    }
}

/** A screen that scrolls under its title. */
@Composable
private fun Titled(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().screenInsets()) {
        TopBar(title, onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), content = content)
    }
}

@Composable
private fun <T> Choices(title: String, options: List<T>, chosen: T, name: (T) -> String, onPick: (T) -> Unit) {
    Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 8.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { FilterChip(it == chosen, { onPick(it) }, { Text(name(it)) }) }
        }
    }
}

/** Every contact in one open file. Notes are not in it, like everywhere else a contact leaves the app. */
@Composable
private fun ExportRow(model: AppViewModel) {
    val context = LocalContext.current
    val app = context.app
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(Nearby.CARD_TYPE)) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        app.scope.launch {
            val contacts = model.everyone.value.people.map { it.contact }
            val written = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                        contacts.forEach { out.write(writeCards(listOf(it.card(it.details, app.phonebook.photo(it))))) }
                        true
                    } ?: false
                } catch (_: IOException) {
                    false
                }
            }
            model.undo = Undo(if (written) "${counted(contacts.size, "contact")} saved" else "The file could not be written")
        }
    }
    ListRow("Save all as a file", detail = "In the open vCard format, without your notes.", onClick = { save.launch("Contacts.vcf") })
}

/** Notes about people who are not among the contacts now. Nothing written is ever thrown away quietly. */
@Composable
fun MissingScreen(model: AppViewModel) {
    val app = LocalContext.current.app
    val everyone by model.everyone.collectAsStateWithLifecycle()
    var giving by remember { mutableStateOf<Missing?>(null) }
    Titled("Notes without a contact", model::back) {
        Hint("These people were deleted in another app, or Contact Scopes doesn't include them. If they come back, so do their notes.")
        everyone.missing.forEach { missing ->
            SectionTitle(missing.link.name) { TextButton({ giving = missing }) { Text("Give to…") } }
            Card { missing.notes.forEach { ListRow(it.text, detail = dayName(java.time.LocalDate.ofEpochDay(it.day))) } }
        }
    }
    giving?.let { missing ->
        PersonPicker(everyone, "Who are these notes about?", onClose = { giving = null }) {
            app.store.giveNotes(missing.link.id, it.contact)
            giving = null
        }
    }
}
