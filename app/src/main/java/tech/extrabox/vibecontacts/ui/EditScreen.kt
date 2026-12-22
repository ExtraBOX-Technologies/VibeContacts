package tech.extrabox.vibecontacts.ui

import android.Manifest
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.extrabox.vibecontacts.app
import tech.extrabox.vibecontacts.data.Birthday
import tech.extrabox.vibecontacts.data.CUSTOM
import tech.extrabox.vibecontacts.data.Contact
import tech.extrabox.vibecontacts.data.Detail
import tech.extrabox.vibecontacts.data.Draft
import tech.extrabox.vibecontacts.data.Kind
import tech.extrabox.vibecontacts.data.PhotoChange
import tech.extrabox.vibecontacts.data.Source

/** A card while it is being changed. Lives in the view model, so turning the phone loses nothing. */
class EditState(val before: Contact?, given: Draft?) {
    /** One detail being written. [key] stays the same while everything else about it changes. */
    class Row(val key: Int, detail: Detail) {
        var detail by mutableStateOf(detail)
    }

    private val start = given?.name?.takeIf { before == null } ?: before?.name
    var first by mutableStateOf(start?.first.orEmpty())
    var last by mutableStateOf(start?.last.orEmpty())
    var middle by mutableStateOf(start?.middle.orEmpty())
    var prefix by mutableStateOf(start?.prefix.orEmpty())
    var suffix by mutableStateOf(start?.suffix.orEmpty())
    var moreNames by mutableStateOf(listOf(middle, prefix, suffix).any(String::isNotBlank))
    var photo by mutableStateOf<PhotoChange>(PhotoChange.Keep)
    val rows = mutableStateListOf<Row>()

    /** The detail that was just added, which gets the keyboard. */
    var fresh by mutableStateOf<Int?>(null)
    private var nextKey = 0

    init {
        before?.details?.filterNot { (it.source as? Source.Row)?.locked == true }?.forEach { rows += Row(nextKey++, it) }
        val known = before?.details.orEmpty().map { it.sameness }.toSet()
        given?.details?.filter { it.sameness !in known && (it.kind.many || rows.none { row -> row.detail.kind == it.kind }) }
            ?.forEach { rows += Row(nextKey++, it) }
        if (before == null && rows.none { it.detail.kind == Kind.Phone }) rows += Row(nextKey++, Detail(Kind.Phone))
    }

    fun add(kind: Kind) {
        fresh = nextKey
        rows += Row(nextKey++, Detail(kind))
    }

    fun draft(): Draft {
        val name = (before?.name ?: tech.extrabox.vibecontacts.data.Name()).copy(
            first = first.trim(), last = last.trim(), middle = middle.trim(), prefix = prefix.trim(), suffix = suffix.trim(),
        )
        // What belongs to other apps was not shown, and is not up for removal.
        val locked = before?.details.orEmpty().filter { (it.source as? Source.Row)?.locked == true }
        return Draft(name, locked + rows.map { it.detail }.filterNot { it.isBlank }, photo)
    }

    fun isChanged(draft: Draft): Boolean =
        draft.name != before?.name || draft.details.toSet() != before.details.toSet() || draft.photo !is PhotoChange.Keep
}

@Composable
fun EditScreen(model: AppViewModel) {
    // Stays on screen while it fades away after saving.
    var last by remember { mutableStateOf(model.editing) }
    model.editing?.let { last = it }
    val edit = last ?: return
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (!context.app.phonebook.mayWrite()) permission.launch(Manifest.permission.WRITE_CONTACTS)
    }

    Column(Modifier.fillMaxSize().screenInsets().imePadding()) {
        TopBar(if (edit.before == null) "New contact" else "Edit", model::back) {
            Button(model::back, Modifier.padding(end = 10.dp)) { Text("Done") }
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Photo(edit)
            val words = KeyboardOptions(capitalization = KeyboardCapitalization.Words)
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { if (edit.before == null && edit.first.isEmpty()) focus.requestFocus() }
            Field(edit.first, { edit.first = it }, "First name", Modifier.focusRequester(focus), words)
            if (edit.moreNames) Field(edit.middle, { edit.middle = it }, "Middle name", options = words)
            Field(edit.last, { edit.last = it }, "Last name", options = words)
            if (edit.moreNames) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Field(edit.prefix, { edit.prefix = it }, "Before, like Dr", Modifier.weight(1f), words)
                    Field(edit.suffix, { edit.suffix = it }, "After, like Jr", Modifier.weight(1f), words)
                }
            }
            // In the order of the card, with new ones at the end of their kind.
            edit.rows.sortedBy { it.detail.kind }.forEach { row -> key(row.key) { DetailEditor(edit, row) } }
            AddField(edit)
        }
    }
}

@Composable
private fun Field(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, options: KeyboardOptions = KeyboardOptions.Default, singleLine: Boolean = true) {
    TextField(
        value,
        onChange,
        modifier.fillMaxWidth(),
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = singleLine,
        shape = RoundedCornerShape(18.dp),
        colors = boxColors(MaterialTheme.colorScheme.surfaceContainer),
        keyboardOptions = options,
    )
}

@Composable
private fun Photo(edit: EditState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // The system's own picker, which hands over one picture and needs no permission.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { squareJpeg(context, uri)?.let { edit.photo = PhotoChange.Set(it) } }
    }
    val pick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    val chosen = (edit.photo as? PhotoChange.Set)?.jpeg
    val has = chosen != null || edit.before?.photo != null && edit.photo is PhotoChange.Keep
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(104.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(onClickLabel = "Choose photo", onClick = pick),
            contentAlignment = Alignment.Center,
        ) {
            when {
                chosen != null -> {
                    val image = remember(chosen) { android.graphics.BitmapFactory.decodeByteArray(chosen, 0, chosen.size)?.asImageBitmap() }
                    if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
                has -> Face(edit.before!!, size = 104.dp)
                else -> Icon(Icons.Rounded.PhotoCamera, null, Modifier.size(34.dp), MaterialTheme.colorScheme.primary)
            }
        }
        Row {
            TextButton(pick) { Text(if (has) "Change photo" else "Add photo") }
            if (has) TextButton({ edit.photo = if (edit.before?.photo != null) PhotoChange.Remove else PhotoChange.Keep }) { Text("Remove") }
        }
    }
}

/** The middle of a picture, as large as Android keeps for contacts. */
private suspend fun squareJpeg(context: Context, uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
    try {
        val picture = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = (PHOTO_SIZE.toFloat() / minOf(info.size.width, info.size.height)).coerceAtMost(1f)
            decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
        }
        val side = minOf(picture.width, picture.height)
        val square = Bitmap.createBitmap(picture, (picture.width - side) / 2, (picture.height - side) / 2, side, side)
        ByteArrayOutputStream().also { square.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
    } catch (_: IOException) {
        null
    }
}

private const val PHOTO_SIZE = 1024

@Composable
private fun DetailEditor(edit: EditState, row: EditState.Row) {
    val detail = row.detail
    val kind = detail.kind
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (edit.fresh == row.key) {
            edit.fresh = null
            focus.requestFocus()
        }
    }
    // Beside the box itself, not halfway between it and its label.
    Row(verticalAlignment = if (kind.parts.isEmpty()) Alignment.Bottom else Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (kind.labels.isNotEmpty()) LabelMenu(row)
            when {
                kind == Kind.Birthday || kind == Kind.Date -> DayEditor(row, focus)
                kind.parts.isNotEmpty() -> kind.parts.forEachIndexed { index, part ->
                    Field(
                        detail.part(index),
                        { text -> row.detail = row.detail.copy(parts = List(kind.parts.size) { if (it == index) text else row.detail.part(it) }) },
                        part,
                        if (index == 0) Modifier.focusRequester(focus) else Modifier,
                        KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                        singleLine = !(kind == Kind.Address && index == 0),
                    )
                }
                else -> Field(
                    detail.value,
                    { row.detail = row.detail.copy(value = it) },
                    kind.title,
                    Modifier.focusRequester(focus),
                    when (kind) {
                        Kind.Phone -> KeyboardOptions(keyboardType = KeyboardType.Phone)
                        Kind.Email -> KeyboardOptions(keyboardType = KeyboardType.Email)
                        Kind.Website -> KeyboardOptions(keyboardType = KeyboardType.Uri)
                        else -> KeyboardOptions(capitalization = KeyboardCapitalization.Words)
                    },
                )
            }
        }
        IconButton({ edit.rows.remove(row) }, Modifier.padding(bottom = 4.dp)) {
            Icon(Icons.Rounded.RemoveCircleOutline, "Remove ${kind.title.lowercase()}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun LabelMenu(row: EditState.Row) {
    var open by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = "Change label") { open = true }.padding(start = 8.dp, top = 6.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(row.detail.labelText, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Icon(Icons.Rounded.ArrowDropDown, null, tint = MaterialTheme.colorScheme.primary)
        }
        DropdownMenu(open, { open = false }) {
            row.detail.kind.labels.forEach { label ->
                DropdownMenuItem({ Text(label.text) }, {
                    open = false
                    row.detail = row.detail.copy(type = label.code, label = "")
                })
            }
            DropdownMenuItem({ Text("Your own word…") }, {
                open = false
                naming = true
            })
        }
    }
    if (naming) {
        EntryDialog("Label", row.detail.label, "Save", onDismiss = { naming = false }) { word ->
            naming = false
            if (word.isNotBlank()) row.detail = row.detail.copy(type = CUSTOM, label = word)
        }
    }
}

/** Day, month and, if known, year. Quicker than paging a calendar back thirty years. */
@Composable
private fun DayEditor(row: EditState.Row, focus: FocusRequester) {
    val start = remember { Birthday.parse(row.detail.value) }
    var day by remember { mutableStateOf(start?.day?.toString().orEmpty()) }
    var month by remember { mutableStateOf(start?.month) }
    var year by remember { mutableStateOf(start?.year?.toString().orEmpty()) }
    var open by remember { mutableStateOf(false) }
    fun put() {
        val date = month?.let { month -> day.toIntOrNull()?.let { Birthday.of(month, it, year.toIntOrNull()?.takeIf { _ -> year.length == 4 }) } }
        row.detail = row.detail.copy(value = date?.stored.orEmpty())
    }
    val digits = KeyboardOptions(keyboardType = KeyboardType.Number)
    if (row.detail.kind == Kind.Birthday) {
        Text("Birthday", Modifier.padding(start = 8.dp, top = 6.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field(day, {
            day = it.filter(Char::isDigit).take(2)
            put()
        }, "Day", Modifier.width(74.dp).focusRequester(focus), digits)
        Box(Modifier.weight(1f)) {
            // Only looks like a field. The box over it takes the tap, so the keyboard stays away.
            Field(month?.let(::monthName).orEmpty(), {}, "Month", Modifier.focusProperties { canFocus = false }.clearAndSetSemantics { })
            Box(
                Modifier
                    .matchParentSize()
                    .clip(RoundedCornerShape(18.dp))
                    .clickable(onClickLabel = "Choose", role = Role.DropdownList) { open = true }
                    .semantics { contentDescription = listOfNotNull("Month", month?.let(::monthName)).joinToString() },
            )
            DropdownMenu(open, { open = false }) {
                (1..12).forEach { number ->
                    DropdownMenuItem({ Text(monthName(number)) }, {
                        open = false
                        month = number
                        put()
                    })
                }
            }
        }
        Field(year, {
            year = it.filter(Char::isDigit).take(4)
            put()
        }, "Year?", Modifier.width(92.dp), digits)
    }
    if (row.detail.value.isEmpty() && (day.isNotEmpty() || month != null || year.isNotEmpty())) {
        Text(if (day.isEmpty() || month == null) "Needs a day and a month." else "There is no such day.", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

private fun monthName(month: Int): String = Month.of(month).getDisplayName(TextStyle.FULL_STANDALONE, Locale.UK)

/** Only what is not on the card yet, so there are never empty boxes to look past. */
@Composable
private fun AddField(edit: EditState) {
    Text("Add", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ADDABLE.filter { kind -> kind.many || edit.rows.none { it.detail.kind == kind } }.forEach { kind ->
            AssistChip({ edit.add(kind) }, { Text(kind.title) }, leadingIcon = { Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)) })
        }
        if (!edit.moreNames) {
            AssistChip({ edit.moreNames = true }, { Text("More name parts") }, leadingIcon = { Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)) })
        }
    }
}

private val ADDABLE = listOf(Kind.Phone, Kind.Email, Kind.Birthday, Kind.Address, Kind.Work, Kind.Nickname, Kind.Website, Kind.Date, Kind.Relation)

@Composable
fun EntryDialog(
    title: String,
    start: String,
    action: String,
    onDismiss: () -> Unit,
    digits: Boolean = false,
    hint: String? = null,
    onDone: (String) -> Unit,
) {
    var text by remember { mutableStateOf(start) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            TextField(
                text,
                { text = it.take(60) },
                singleLine = true,
                supportingText = hint?.let { { Text(it) } },
                shape = RoundedCornerShape(14.dp),
                colors = boxColors(MaterialTheme.colorScheme.surfaceContainerHighest),
                keyboardOptions = KeyboardOptions(keyboardType = if (digits) KeyboardType.NumberPassword else KeyboardType.Text),
            )
        },
        confirmButton = { TextButton({ onDone(text.trim()) }) { Text(action) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
