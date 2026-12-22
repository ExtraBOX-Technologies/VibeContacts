package tech.extrabox.vibecontacts.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import tech.extrabox.vibecontacts.data.Cut
import tech.extrabox.vibecontacts.data.firstCut
import tech.extrabox.vibecontacts.data.photo
import tech.extrabox.vibecontacts.data.picture

/** A picture to cut someone's photo from. */
class Cropping(val picture: Uri, val onDone: (ByteArray) -> Unit)

/** Lets the user choose a picture and then the part of it to use. The system's own picker needs no permission. */
@Composable
fun rememberPhotoPicker(model: AppViewModel, onDone: (ByteArray) -> Unit): () -> Unit {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) model.cropping = Cropping(uri, onDone)
    }
    return { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
}

/** Move and zoom a picture under a circle. */
@Composable
fun CropScreen(model: AppViewModel, cropping: Cropping) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var picture by remember(cropping) { mutableStateOf<Bitmap?>(null) }
    var cut by remember(cropping) { mutableStateOf<Cut?>(null) }
    BackHandler { model.cropping = null }
    LaunchedEffect(cropping) {
        val read = picture(context, cropping.picture)
        if (read == null) {
            model.cropping = null
            model.undo = Undo("This picture can't be opened")
        } else {
            cut = read.firstCut()
            picture = read
        }
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.screenInsets()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ model.cropping = null }) { Icon(Icons.Rounded.Close, "Cancel") }
                Text("Move and zoom", Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.titleLarge)
                Button(
                    {
                        val from = picture ?: return@Button
                        val part = cut ?: return@Button
                        scope.launch {
                            val photo = from.photo(part)
                            model.cropping = null
                            cropping.onDone(photo)
                        }
                    },
                    Modifier.padding(end = 10.dp),
                    enabled = picture != null,
                ) { Text("Use") }
            }
            val shown = picture
            val part = cut
            if (shown == null || part == null) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else {
                Under(shown, part, Modifier.weight(1f)) { cut = it }
                Slider(
                    part.zoom,
                    { cut = part.zoomed(it) },
                    Modifier.align(Alignment.CenterHorizontally).widthIn(max = 420.dp).padding(horizontal = 32.dp, vertical = 14.dp).semantics { contentDescription = "Zoom" },
                )
            }
        }
    }
}

@Composable
private fun Under(picture: Bitmap, cut: Cut, modifier: Modifier, onCut: (Cut) -> Unit) {
    val image = remember(picture) { picture.asImageBitmap() }
    val now = remember { mutableStateOf(cut) }
    now.value = cut
    val shade = MaterialTheme.colorScheme.background.copy(alpha = 0.78f)
    BoxWithConstraints(modifier.fillMaxWidth().clipToBounds()) {
        val circle = minOf(constraints.maxWidth, constraints.maxHeight) * 0.88f
        Canvas(
            Modifier.fillMaxSize()
                .semantics { contentDescription = "Your picture. The part in the circle becomes the photo." }
                .pointerInput(picture, circle) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val perPixel = now.value.side / circle
                        now.value = now.value.scaled(zoom).moved(-pan.x * perPixel, -pan.y * perPixel)
                        onCut(now.value)
                    }
                },
        ) {
            val scale = circle / cut.side
            val frame = Rect(Offset((size.width - circle) / 2, (size.height - circle) / 2), androidx.compose.ui.geometry.Size(circle, circle))
            drawImage(
                image,
                dstOffset = IntOffset((frame.left - cut.left * scale).toInt(), (frame.top - cut.top * scale).toInt()),
                dstSize = IntSize((cut.width * scale).toInt(), (cut.height * scale).toInt()),
                filterQuality = FilterQuality.Medium,
            )
            clipPath(Path().apply { addOval(frame) }, ClipOp.Difference) { drawRect(shade) }
            drawCircle(Color.White, circle / 2, frame.center, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
        }
    }
}
