package tech.extrabox.vibecontacts.ui

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ContactPage
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.extrabox.vibecontacts.app
import tech.extrabox.vibecontacts.data.Likeness
import tech.extrabox.vibecontacts.data.Person
import tech.extrabox.vibecontacts.data.same
import tech.extrabox.vibecontacts.localsend.IncomingOffer
import tech.extrabox.vibecontacts.localsend.ReceiveState
import tech.extrabox.vibecontacts.nearby.Nearby
import tech.extrabox.vibecontacts.nearby.NearbyStatus
import tech.extrabox.vibecontacts.nearby.Notices
import tech.extrabox.vibecontacts.vcard.ReceivedCard
import tech.extrabox.vibecontacts.vcard.readCards

/** Asks for what LocalSend needs. Returns a function that starts the asking. */
@Composable
fun rememberNearbyPermission(): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        context.app.nearby.recheck()
        // Once refused for good, Android answers without showing anything.
        if (!context.app.nearby.hasPermission()) {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
            )
        }
    }
    return {
        launcher.launch(
            buildList {
                if (Build.VERSION.SDK_INT >= Nearby.LOCAL_NETWORK_SDK) add(Nearby.LOCAL_NETWORK)
                // Only GrapheneOS lets the user withhold this one. Elsewhere it is always granted.
                add(Manifest.permission.INTERNET)
            }.toTypedArray(),
        )
    }
}

fun statusText(status: NearbyStatus, name: String? = null): Pair<String, String> = when (status) {
    NearbyStatus.Ready -> "Ready to receive" to if (name == null) "" else "Others see this phone as “$name”."
    NearbyStatus.Starting, NearbyStatus.Off -> "Starting" to "One moment."
    NearbyStatus.NoNetwork -> "Not on a network" to "Join the same Wi-Fi as the other device."
    NearbyStatus.NeedsPermission ->
        "Not allowed yet" to "Sending to devices around you needs the network. Everything else works without it."
    NearbyStatus.Failed -> "Could not start" to "Another app may be in the way. Close it and try again."
}

fun deviceIcon(type: String?): ImageVector = when (type) {
    "mobile" -> Icons.Rounded.PhoneAndroid
    "web" -> Icons.Rounded.Language
    "headless" -> Icons.Rounded.Terminal
    "server" -> Icons.Rounded.Dns
    else -> Icons.Rounded.Computer
}

/** Receiving, the user's own card, and cards that came in. */
@Composable
fun NearbyScreen(model: AppViewModel) {
    val context = LocalContext.current
    val app = context.app
    val status by app.nearby.status.collectAsStateWithLifecycle()
    val settings by model.settings.collectAsStateWithLifecycle()
    val everyone by model.everyone.collectAsStateWithLifecycle()
    val waiting by app.store.waiting.collectAsStateWithLifecycle()
    val askPermission = rememberNearbyPermission()
    var choosingMe by remember { mutableStateOf(false) }
    val me = everyone.byLink[settings.me]
    LaunchedEffect(Unit) { app.nearby.browse() }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).screenInsets().padding(horizontal = 16.dp).padding(top = 14.dp, bottom = 104.dp),
    ) {
        Text("Nearby", style = MaterialTheme.typography.displaySmall)
        Card(Modifier.padding(top = 14.dp)) {
            val (title, detail) = statusText(status, settings.deviceName)
            Row(Modifier.padding(start = 10.dp, end = 18.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Listening(status == NearbyStatus.Ready, Modifier.size(92.dp))
                Column(Modifier.padding(start = 8.dp).weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleLarge)
                    Hint(detail)
                    if (status == NearbyStatus.NeedsPermission) Button(askPermission, Modifier.padding(top = 8.dp)) { Text("Allow") }
                }
            }
        }

        SectionTitle("Your own card")
        Card {
            if (me == null) {
                ListRow("Choose your card", icon = Icons.Rounded.AccountCircle, detail = "Then you can hand it to someone in two taps.", onClick = { choosingMe = true })
            } else {
                PersonRow(me.contact, null, onClick = { model.openCard(me.id) }) {
                    Button({ model.sharing = me.id }) { Text("Send") }
                }
            }
        }

        if (waiting.isNotEmpty()) {
            SectionTitle("Not added yet")
            Card {
                waiting.forEach { one ->
                    val names = remember(one) { readCards(one.content).joinToString { it.title } }
                    ListRow(names, icon = Icons.Rounded.ContactPage, detail = "From ${one.from}  ·  ${ago(one.time)}", onClick = { model.lookAt(one) })
                }
            }
        }
        Hint(
            "To send someone else's card, open it and tap Send. The other device needs LocalSend or VibeContacts, on the same network.",
            Modifier.padding(top = 18.dp),
        )
    }
    if (choosingMe) {
        PersonPicker(everyone, "Which one is you?", onClose = { choosingMe = false }, onNew = {
            choosingMe = false
            model.edit(null)
        }) { person ->
            choosingMe = false
            app.store.withLink(person.contact) { link -> app.settings.update { it.copy(me = link) } }
        }
    }
}

/** Shows up over any screen when something is coming in. */
@Composable
fun IncomingSheet(model: AppViewModel) {
    val nearby = LocalContext.current.app.nearby
    val state by nearby.receiving.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { nearby.unwanted.collect { model.undo = Undo("$it tried to send something that isn't a contact") } }
    val offer = state.offer ?: return
    LaunchedEffect(state) {
        val finished = state as? ReceiveState.Finished ?: return@LaunchedEffect
        nearby.dismissReceived(finished.offer)
        if (finished.saved.isEmpty()) model.undo = Undo("The card from ${finished.offer.sender.alias} did not arrive") else model.lookAtWaiting()
    }
    if (state is ReceiveState.Finished) return
    // Each transfer gets its own sheet. A shared one, once swiped away, would hide the next transfer too.
    key(offer.sessionId) { IncomingSheet(model, state, offer) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IncomingSheet(model: AppViewModel, state: ReceiveState, offer: IncomingOffer) {
    val nearby = LocalContext.current.app.nearby
    // Swiping away a question by accident would lose it.
    val sheet = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden || nearby.receiving.value is ReceiveState.Message },
    )
    ModalBottomSheet(onDismissRequest = { nearby.dismissReceived(offer) }, sheetState = sheet) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 22.dp).padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DeviceFace(offer.sender.deviceType, offer.provenFingerprint ?: offer.sender.fingerprint, size = 72.dp, busy = state is ReceiveState.Receiving)
            when (state) {
                is ReceiveState.Message -> Message(model, offer, state.text)
                else -> Asking(offer, enabled = state is ReceiveState.Asking)
            }
        }
    }
}

@Composable
private fun Asking(offer: IncomingOffer, enabled: Boolean) {
    val nearby = LocalContext.current.app.nearby
    var always by remember(offer) { mutableStateOf(false) }
    Text("${offer.sender.alias} wants to send you a contact", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
    Hint(Notices.cardNames(offer))
    if (offer.provenFingerprint != null) {
        ListRow("Always accept from this device", onClick = { always = !always }) { Switch(always, { always = it }) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton({ nearby.decline(offer.sessionId) }, Modifier.weight(1f), enabled) { Text("Decline") }
        Button({ nearby.accept(offer, always) }, Modifier.weight(1f), enabled) { Text("Accept") }
    }
}

@Composable
private fun Message(model: AppViewModel, offer: IncomingOffer, text: String) {
    val nearby = LocalContext.current.app.nearby
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val dismiss = { nearby.dismissReceived(offer) }
    Text("Message from ${offer.sender.alias}", style = MaterialTheme.typography.titleLarge)
    Card(color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        SelectionContainer {
            Text(text, Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()).padding(16.dp))
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        TextButton(dismiss) { Text("Done") }
        // Some people send the inside of a contact file as text.
        if (text.contains("BEGIN:VCARD", ignoreCase = true)) {
            Button({
                dismiss()
                model.lookAt(readCards(text.toByteArray()))
            }) { Text("Open card") }
        } else {
            Button({
                scope.launch {
                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Message", text)))
                    dismiss()
                }
            }) { Text("Copy") }
        }
    }
}

/** Cards that came in or were opened from a file, before anything is added. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LookingSheet(model: AppViewModel, looking: Looking) {
    val everyone by model.everyone.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = { model.looking = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            looking.from?.let { Hint("From $it", Modifier.padding(bottom = 10.dp)) }
            val only = looking.cards.singleOrNull()
            if (only != null) One(model, only, looking, remember(only, everyone) { same(only, everyone.people) }?.id?.let(everyone.byId::get)) else Many(model, looking)
        }
    }
}

@Composable
private fun One(model: AppViewModel, card: ReceivedCard, looking: Looking, known: Person?) {
    val picture = remember(card) { card.photo?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } }
    if (picture != null) {
        Image(picture, null, Modifier.size(88.dp).clip(CircleShape), contentScale = ContentScale.Crop)
    }
    Text(card.title, Modifier.padding(top = 10.dp, start = 22.dp, end = 22.dp), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
    Column(Modifier.padding(vertical = 10.dp).heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
        card.details.forEach { ListRow(it.shown, detail = it.labelText, modifier = Modifier.padding(horizontal = 4.dp)) }
        card.notes.forEach { ListRow(it, detail = "Note on the card. It goes with your private notes.", modifier = Modifier.padding(horizontal = 4.dp)) }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (known != null) {
            Button({ model.add(card, known) }, Modifier.fillMaxWidth()) { Text("Add to ${known.title}") }
            OutlinedButton({ model.add(listOf(card)) }, Modifier.fillMaxWidth()) { Text("Make a new contact") }
        } else {
            Button({ model.add(listOf(card)) }, Modifier.fillMaxWidth()) { Text("Add contact") }
        }
        TextButton(model::done, Modifier.align(Alignment.CenterHorizontally)) { Text(if (looking.waiting != null) "Don't keep it" else "Cancel") }
    }
}

@Composable
private fun Many(model: AppViewModel, looking: Looking) {
    val everyone by model.everyone.collectAsStateWithLifecycle()
    /** Who each card is about, for those already in the contacts. */
    val here by produceState<List<Person?>?>(null, looking, everyone.loaded) {
        value = if (!everyone.loaded) null else withContext(Dispatchers.Default) {
            val likeness = Likeness(everyone.people)
            looking.cards.map { card -> likeness.find(card)?.takeIf { it.sure }?.people?.first() }
        }
    }
    val known = here
    Text(counted(looking.cards.size, "contact"), style = MaterialTheme.typography.headlineSmall)
    if (known == null) {
        CircularProgressIndicator(Modifier.padding(40.dp))
        return
    }
    var chosen by remember(known) { mutableStateOf(known.indices.filter { known[it] == null }.toSet()) }
    val photos = remember(known) { known.indices.filter { looking.cards[it].photo != null && known[it]?.contact?.let { contact -> contact.photo == null } == true } }
    androidx.compose.foundation.lazy.LazyColumn(Modifier.padding(vertical = 10.dp).heightIn(max = 420.dp)) {
        items(looking.cards.size) { index ->
            val card = looking.cards[index]
            val toggle = { chosen = if (index in chosen) chosen - index else chosen + index }
            val detail = if (known[index] != null) "Already in your contacts" else card.details.firstOrNull { it.text != card.title }?.shown?.lineSequence()?.first()
            ListRow(card.title, detail = detail, onClick = toggle) {
                Checkbox(index in chosen, { toggle() })
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (photos.isNotEmpty()) {
            OutlinedButton({ model.photosFrom(photos.map(looking.cards::get)) }, Modifier.fillMaxWidth()) {
                Text(if (photos.size == 1) "Take the missing photo" else "Take the ${photos.size} missing photos")
            }
        }
        Button({ model.add(looking.cards.filterIndexed { index, _ -> index in chosen }) }, Modifier.fillMaxWidth(), enabled = chosen.isNotEmpty()) {
            Text("Add ${counted(chosen.size, "contact")}")
        }
    }
    TextButton(model::done) { Text(if (looking.waiting != null) "Don't keep them" else "Cancel") }
}
