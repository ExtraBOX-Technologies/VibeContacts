package tech.extrabox.vibecontacts.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import tech.extrabox.vibecontacts.app
import tech.extrabox.vibecontacts.data.Deed
import tech.extrabox.vibecontacts.data.Kind
import tech.extrabox.vibecontacts.localsend.Peer
import tech.extrabox.vibecontacts.nearby.NearbyStatus
import tech.extrabox.vibecontacts.nearby.Payload
import tech.extrabox.vibecontacts.nearby.SendState
import tech.extrabox.vibecontacts.vcard.card

/** What most people give out. The rest is one tick away. */
private val USUAL = setOf(Kind.Phone, Kind.Email, Kind.Work, Kind.Nickname, Kind.Website)

/** Choose what to pass on about someone, then where to. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareSheet(model: AppViewModel, id: Long, onClose: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val nearby = app.nearby
    val everyone by model.everyone.collectAsStateWithLifecycle()
    val contact = everyone.byId[id]?.contact ?: return
    val sends by nearby.sends.collectAsStateWithLifecycle()
    var leftOut by remember(id) { mutableStateOf(contact.details.filter { it.kind !in USUAL }.map { it.sameness }.toSet()) }
    var withPhoto by remember(id) { mutableStateOf(contact.photo != null) }
    var asText by rememberSaveable { mutableStateOf(false) }
    var pinFor by remember { mutableStateOf<Peer?>(null) }
    val photo by produceState<ByteArray?>(null, contact.photo) { value = app.phonebook.photo(contact) }
    LaunchedEffect(Unit) { nearby.clearFinishedSends() }

    fun payload() = Payload(contact.card(contact.details.filter { it.sameness !in leftOut }, photo.takeIf { withPhoto && !asText }), asText, contact)

    ModalBottomSheet(
        onDismissRequest = {
            nearby.clearFinishedSends()
            onClose()
        },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.padding(bottom = 22.dp)) {
            Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Face(contact)
                Text("Send ${contact.title}", style = MaterialTheme.typography.titleLarge, maxLines = 2)
            }
            Column(Modifier.padding(top = 8.dp).heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                contact.details.forEach { detail ->
                    val key = detail.sameness
                    Choice(detail.labelText, detail.shown.replace('\n', ' '), key !in leftOut) { leftOut = if (key in leftOut) leftOut - key else leftOut + key }
                }
                if (contact.photo != null && !asText) Choice("Photo", null, withPhoto) { withPhoto = !withPhoto }
            }
            Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Lock, null, Modifier.size(16.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                Hint("Your notes, and how you know them, never go along.")
            }
            Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!asText, { asText = false }, { Text("Contact card") })
                FilterChip(asText, { asText = true }, { Text("Plain text") })
            }
            Devices(Modifier.padding(horizontal = 20.dp)) { peer, state ->
                when {
                    state == null || state is SendState.Failed -> nearby.send(peer, payload())
                    state is SendState.NeedsPin -> pinFor = peer
                    state.isActive -> nearby.cancelSend(peer.fingerprint)
                }
            }
            FilledTonalButton({
                if (shareToApps(context, payload().card, asText)) app.store.record(contact, Deed.Shared)
            }, Modifier.padding(horizontal = 20.dp).padding(top = 10.dp)) {
                Icon(Icons.Rounded.Share, null, Modifier.size(18.dp))
                Text("Other apps", Modifier.padding(start = 8.dp))
            }
        }
    }
    pinFor?.let { peer ->
        EntryDialog("PIN for ${peer.alias}", "", "Send", onDismiss = { pinFor = null }, digits = true) { pin ->
            pinFor = null
            if (pin.isNotEmpty()) nearby.send(peer, payload(), pin)
        }
    }
    LaunchedEffect(sends) {
        // Ask for the PIN as soon as it turns out to be needed.
        sends.values.find { it.state == SendState.NeedsPin(wrong = false) }?.let { pinFor = it.peer }
    }
}

@Composable
private fun Choice(label: String, value: String?, chosen: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(start = 20.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = if (value == null) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.labelMedium)
            if (value != null) Text(value, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Checkbox(chosen, { onToggle() })
    }
}

/** Devices around that can take something, or why there are none. */
@Composable
fun Devices(modifier: Modifier = Modifier, onDevice: (Peer, SendState?) -> Unit) {
    val nearby = LocalContext.current.app.nearby
    val status by nearby.status.collectAsStateWithLifecycle()
    val peers by nearby.peers.collectAsStateWithLifecycle()
    val sends by nearby.sends.collectAsStateWithLifecycle()
    val askPermission = rememberNearbyPermission()
    var adding by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { nearby.browse() }
    Column(modifier) {
        // Always as high as a row of devices, so nothing jumps from under a finger when one turns up.
        Column(Modifier.heightIn(min = 120.dp), verticalArrangement = Arrangement.Center) {
            if (status == NearbyStatus.Ready && (peers.isNotEmpty() || sends.isNotEmpty())) {
                // A device keeps its place while something is on its way to it.
                val shown = (peers + sends.values.map { it.peer }).distinctBy { it.fingerprint }
                LazyRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(shown, key = { it.fingerprint }) { peer ->
                        val state = sends[peer.fingerprint]?.state
                        Target(peer, state) { onDevice(peer, state) }
                    }
                }
                sends.values.map { it.state }.filterIsInstance<SendState.Failed>().forEach {
                    Text(it.message, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
            } else {
                val (title, detail) = when (status) {
                    NearbyStatus.Ready -> "Looking for devices" to "Open LocalSend on the other device, on the same network."
                    else -> statusText(status)
                }
                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Listening(status == NearbyStatus.Ready, Modifier.size(72.dp))
                    Column {
                        Text(title, style = MaterialTheme.typography.titleMedium)
                        Hint(detail)
                        if (status == NearbyStatus.NeedsPermission) Button(askPermission, Modifier.padding(top = 8.dp)) { Text("Allow") }
                    }
                }
            }
        }
        if (status == NearbyStatus.Ready) {
            TextButton({ adding = true }) { Text("Enter an address") }
        }
    }
    if (adding) AddressDialog { adding = false }
}

@Composable
private fun Target(peer: Peer, state: SendState?, onClick: () -> Unit) {
    val detail = when (state) {
        null -> peer.deviceModel ?: if (peer.https) null else "Not encrypted"
        SendState.Waiting -> "Waiting"
        SendState.Sending -> "Sending"
        is SendState.NeedsPin -> if (state.wrong) "Wrong PIN" else "Needs PIN"
        SendState.Done -> "Sent"
        is SendState.Failed -> "Try again"
    }
    Column(
        Modifier
            .width(92.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(
                enabled = state !is SendState.Done,
                onClickLabel = if (state?.isActive == true) "Cancel" else "Send to ${peer.alias}",
                onClick = onClick,
            )
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        DeviceFace(peer.deviceType, peer.fingerprint, busy = state?.isActive == true) {
            if (state is SendState.Done) Badge(Icons.Rounded.Check)
            if (state is SendState.Failed) Badge(Icons.Rounded.PriorityHigh, bad = true)
        }
        Text(peer.alias, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (detail != null) {
            Text(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Each device keeps one colour, taken from its certificate, so it is easy to find again. */
private fun deviceColor(fingerprint: String): Color {
    val hue = (fingerprint.take(4).toIntOrNull(16) ?: fingerprint.hashCode()).mod(360)
    return Color.hsl(hue.toFloat(), 0.42f, 0.56f)
}

@Composable
fun DeviceFace(type: String?, fingerprint: String, modifier: Modifier = Modifier, size: Dp = 60.dp, busy: Boolean = false, badge: @Composable () -> Unit = {}) {
    Box(modifier.size(size + 10.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(size).background(deviceColor(fingerprint), CircleShape), contentAlignment = Alignment.Center) {
            Icon(deviceIcon(type), null, Modifier.size(size * 0.46f), Color.White)
        }
        if (busy) CircularProgressIndicator(Modifier.fillMaxSize(), strokeWidth = 3.dp)
        Box(Modifier.align(Alignment.BottomEnd)) { badge() }
    }
}

@Composable
private fun Badge(icon: ImageVector, bad: Boolean = false) {
    val color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val content = if (bad) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary
    Box(Modifier.size(22.dp).background(color, CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(15.dp), content)
    }
}

@Composable
private fun AddressDialog(onClose: () -> Unit) {
    val nearby = LocalContext.current.app.nearby
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Enter an address") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("LocalSend shows a device's address on its receive screen.")
                TextField(
                    address,
                    {
                        address = it
                        failed = false
                    },
                    singleLine = true,
                    isError = failed,
                    placeholder = { Text("192.168.1.20") },
                    supportingText = if (failed) {
                        { Text("No LocalSend device answered there.") }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
            }
        },
        confirmButton = {
            TextButton({
                busy = true
                scope.launch {
                    val found = nearby.connect(address)
                    busy = false
                    if (found == null) failed = true else onClose()
                }
            }, enabled = !busy && address.isNotBlank()) { Text(if (busy) "Looking" else "Find") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}
