package tech.extrabox.vibecontacts.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import tech.extrabox.vibecontacts.app
import tech.extrabox.vibecontacts.data.Draft
import tech.extrabox.vibecontacts.data.Name
import tech.extrabox.vibecontacts.data.People
import tech.extrabox.vibecontacts.data.PhotoChange

@Composable
fun AppRoot(model: AppViewModel) {
    val context = LocalContext.current
    val app = context.app
    var allowed by remember { mutableStateOf(app.phonebook.mayRead()) }
    allowed = rememberOnResume { app.phonebook.mayRead() } || allowed && app.phonebook.mayRead()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        allowed = app.phonebook.mayRead()
        app.phonebook.refresh()
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (allowed) {
            Main(model)
        } else {
            Welcome { launcher.launch(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)) }
        }
    }
}

@Composable
private fun Welcome(onAllow: () -> Unit) {
    val context = LocalContext.current
    var asked by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().screenInsets().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Listening(active = true, Modifier.size(150.dp))
        Text(
            "The people you know, and what you want to remember",
            Modifier.padding(top = 24.dp),
            style = MaterialTheme.typography.displaySmall,
            textAlign = TextAlign.Center,
        )
        Text(
            "VibeContacts shows the contacts on this phone. Your notes about people stay in the app, " +
                "where other apps can't read them.",
            Modifier.padding(top = 16.dp, bottom = 32.dp).widthIn(max = 420.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button({
            asked = true
            onAllow()
        }) { Text("Show my contacts") }
        if (asked) {
            TextButton({
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                )
            }) { Text("Open system settings") }
        }
    }
}

@Composable
private fun Main(model: AppViewModel) {
    val saved = rememberSaveableStateHolder()
    val top = model.stack.lastOrNull()
    BackHandler(enabled = top != null || model.tab != Tab.Home) {
        if (top != null) model.back() else model.show(Tab.Home)
    }

    AnimatedContent(
        targetState = top ?: model.tab,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "screen",
    ) { target ->
        saved.SaveableStateProvider(target.toString()) {
            when (target) {
                Tab.Home -> HomeScreen(model)
                Tab.Contacts -> ContactsScreen(model)
                Tab.Nearby -> NearbyScreen(model)
                is Screen.Card -> CardScreen(model, target.contact)
                Screen.Edit -> EditScreen(model)
                is Screen.WriteNote -> WriteNoteScreen(model, target.note)
                Screen.Search -> SearchScreen(model)
                Screen.Activity -> ActivityScreen(model)
                Screen.Missing -> MissingScreen(model)
                Screen.Settings -> SettingsScreen(model)
                Screen.Twins -> TwinsScreen(model)
                Screen.Photos -> PhotosScreen(model)
            }
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            visible = top == null,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
        ) { BottomBar(model) }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        UndoBar(model, Modifier.imePadding().navigationBarsPadding().padding(bottom = if (top == null) 92.dp else 20.dp))
    }

    model.sharing?.let { id -> ShareSheet(model, id) { model.sharing = null } }
    model.looking?.let { LookingSheet(model, it) }
    model.refused?.let { RefusedDialog(it) { model.refused = null } }
    model.addTo?.let { given -> AddToSheet(model, given) { model.addTo = null } }
    model.photoFor?.let { photo -> PhotoForSheet(model, photo) { model.photoFor = null } }
    IncomingSheet(model)
    model.cropping?.let { CropScreen(model, it) }
}

/** The three places in the app, and beside them the one thing to do in each. */
@Composable
private fun BottomBar(model: AppViewModel) {
    Row(
        Modifier.navigationBarsPadding().padding(bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 10.dp) {
            Row(Modifier.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TabButton(Tab.Home, Icons.Rounded.Home, model)
                TabButton(Tab.Contacts, Icons.Rounded.People, model)
                TabButton(Tab.Nearby, Icons.Rounded.WifiTethering, model)
            }
        }
        when (model.tab) {
            Tab.Home -> MainAction(Icons.Rounded.EditNote, "Write a note", model::writeNote)
            Tab.Contacts -> MainAction(Icons.Rounded.PersonAdd, "New contact") { model.edit(null) }
            Tab.Nearby -> Unit
        }
    }
}

@Composable
private fun MainAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    FloatingActionButton(
        onClick,
        shape = CircleShape,
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
    ) { Icon(icon, label, Modifier.size(28.dp)) }
}

@Composable
private fun TabButton(tab: Tab, icon: ImageVector, model: AppViewModel) {
    val chosen = model.tab == tab
    val background by animateColorAsState(
        if (chosen) MaterialTheme.colorScheme.primary else Color.Transparent,
        label = "tab",
    )
    val content = if (chosen) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .clip(CircleShape)
            .background(background)
            .selectable(selected = chosen, role = Role.Tab) { model.show(tab) }
            .padding(horizontal = 18.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, if (chosen) null else tab.label, Modifier.size(22.dp), content)
        AnimatedVisibility(chosen) {
            Text(tab.label, color = content, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

/** Says what just happened and, for a few seconds, offers to take it back. */
@Composable
private fun UndoBar(model: AppViewModel, modifier: Modifier = Modifier) {
    val undo = model.undo
    // Stays readable while the bar moves away.
    var last by remember { mutableStateOf<Undo?>(null) }
    LaunchedEffect(undo) {
        if (undo == null) return@LaunchedEffect
        last = undo
        delay(People.UNDO_MS)
        model.undo = null
    }
    AnimatedVisibility(
        visible = undo != null,
        modifier = modifier.padding(horizontal = 16.dp),
        enter = slideInVertically { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut(),
    ) {
        Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.inverseSurface, shadowElevation = 8.dp) {
            val shown = undo ?: last ?: return@Surface
            Row(
                Modifier.padding(start = 22.dp, end = if (shown.onUndo == null) 22.dp else 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    shown.text,
                    Modifier.padding(vertical = 14.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
                shown.onUndo?.let { back ->
                    TextButton({
                        model.undo = null
                        back()
                    }) { Text("Undo", color = MaterialTheme.colorScheme.inversePrimary) }
                }
            }
        }
    }
}

@Composable
private fun RefusedDialog(refused: Refused, onClose: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Android didn't allow this change") },
        text = {
            Text(
                "VibeContacts can read your contacts here, but not change them. With Contact Scopes on GrapheneOS " +
                    "that is always so.\n\nYou can make the change in the phone's own contacts app. Notes work either way.",
            )
        },
        confirmButton = {
            TextButton({
                onClose()
                handOver(context, refused.before, refused.draft, refused.onCard)
            }) { Text("Open it there") }
        },
        dismissButton = { TextButton(onClose) { Text("Close") } },
    )
}

/** Another app gave a picture. Whose photo is it? */
@Composable
private fun PhotoForSheet(model: AppViewModel, photo: ByteArray, onClose: () -> Unit) {
    val everyone by model.everyone.collectAsStateWithLifecycle()
    PersonPicker(
        everyone,
        title = "Whose photo is this?",
        onClose = onClose,
        onNew = {
            onClose()
            model.edit(null, Draft(Name(), emptyList(), PhotoChange.Set(photo)))
        },
    ) { person ->
        onClose()
        model.openCard(person.id)
        model.setPhoto(person.contact, photo)
    }
}

/** Another app gave a number or address. Whose is it? */
@Composable
private fun AddToSheet(model: AppViewModel, given: Draft, onClose: () -> Unit) {
    val everyone by model.everyone.collectAsStateWithLifecycle()
    PersonPicker(
        everyone,
        title = "Add ${given.details.firstOrNull()?.text ?: "this"} to",
        onClose = onClose,
        onNew = {
            onClose()
            model.edit(null, given)
        },
    ) { person ->
        onClose()
        model.openCard(person.id)
        model.edit(person.contact, given)
    }
}
