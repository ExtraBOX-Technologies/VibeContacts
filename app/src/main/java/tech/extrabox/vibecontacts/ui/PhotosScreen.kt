package tech.extrabox.vibecontacts.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import tech.extrabox.vibecontacts.app
import tech.extrabox.vibecontacts.data.FoundPhoto
import tech.extrabox.vibecontacts.data.PhotoSearch

/** Lets the user pick a contacts file from another phone or address book, for the photos in it. */
@Composable
fun PhotosRow(model: AppViewModel) {
    val app = LocalContext.current.app
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        app.photos.read { app.contentResolver.openInputStream(uri) }
        model.open(Screen.Photos)
    }
    ListRow(
        "Photos from a file",
        detail = "Takes only the missing photos from a contacts file (.vcf) of another address book.",
        onClick = { pick.launch(arrayOf("text/x-vcard", "text/vcard", "text/directory", "application/octet-stream")) },
    )
}

@Composable
fun PhotosScreen(model: AppViewModel) {
    val state by LocalContext.current.app.photos.state.collectAsStateWithLifecycle()
    // The last thing to show while the screen fades away.
    var last by remember { mutableStateOf(state) }
    state?.let { last = it }
    Column(Modifier.fillMaxSize().screenInsets()) {
        TopBar("Photos from a file", model::back)
        when (val now = last) {
            null -> Hint("Choose the file again in the settings.", Modifier.padding(24.dp))
            is PhotoSearch.Reading -> Busy(if (now.cards == 0) "Reading the file…" else "Reading the file… ${counted(now.cards, "card")}", null)
            is PhotoSearch.Adding -> Busy("Adding photos… ${now.done} of ${now.of}", now.done.toFloat() / now.of)
            PhotoSearch.Unreadable -> EmptyState(Icons.Rounded.PhotoCamera, "No contact cards in this file", "It takes a contacts file in the vCard format, which ends in .vcf.")
            is PhotoSearch.Found -> if (now.found.isEmpty()) {
                EmptyState(Icons.Rounded.PhotoCamera, "No new photos", nothing(now))
            } else {
                Found(model, now)
            }
        }
    }
}

private fun nothing(found: PhotoSearch.Found): String = when {
    found.photos == 0 -> "None of the cards in this file has a photo."
    found.strangers == found.photos -> "${counted(found.photos, "card")} in the file with a photo, but not of anyone in your contacts."
    else -> "Everyone in the file with a photo has one here already."
}

@Composable
private fun Busy(text: String, progress: Float?) {
    Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(text, style = MaterialTheme.typography.bodyLarge)
        if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
    }
}

@Composable
private fun Found(model: AppViewModel, result: PhotoSearch.Found) {
    var chosen by remember(result) { mutableStateOf(result.found.filter { it.sure }.map { it.person.id }.toSet()) }
    Column {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 12.dp)) {
            item {
                Hint(
                    "Only people without a photo are here. Nothing else in the file is used." +
                        if (result.strangers == 0) "" else " ${counted(result.strangers, "photo")} in it ${if (result.strangers == 1) "is of someone" else "are of people"} not in your contacts.",
                    Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
            items(result.found, key = { it.person.id }) { photo ->
                val id = photo.person.id
                PhotoRow(photo, id in chosen) { chosen = if (id in chosen) chosen - id else chosen + id }
            }
        }
        Button(
            { model.addPhotos(result.found.filter { it.person.id in chosen }) },
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            enabled = chosen.isNotEmpty(),
        ) { Text("Add ${counted(chosen.size, "photo")}") }
    }
}

@Composable
private fun PhotoRow(photo: FoundPhoto, chosen: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(photo.file, null, Modifier.size(52.dp).clip(CircleShape), contentScale = ContentScale.Crop)
        Column(Modifier.weight(1f)) {
            Text(photo.person.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!photo.named.equals(photo.person.title, ignoreCase = true) || !photo.sure) {
                Text(
                    if (photo.sure) "“${photo.named}” in the file" else "“${photo.named}” in the file. The same person?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Checkbox(chosen, { onClick() })
    }
}
