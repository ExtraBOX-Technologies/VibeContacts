package tech.extrabox.vibecontacts.ui

import android.text.format.DateUtils
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil3.compose.AsyncImage
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import tech.extrabox.vibecontacts.data.Contact

fun counted(count: Int, one: String, many: String = one + "s") =
    if (count == 1) "1 $one" else "%,d $many".format(count)

private val SHORT_DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)
private val LONG_DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.UK)
val FULL_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK)

fun shortDay(date: LocalDate): String = SHORT_DAY.format(date)

/** "Today", "Yesterday", or the date. The year only when it is another one. */
fun dayName(date: LocalDate, today: LocalDate = LocalDate.now()): String = when {
    date == today -> "Today"
    date == today.minusDays(1) -> "Yesterday"
    date.year == today.year -> SHORT_DAY.format(date)
    else -> LONG_DAY.format(date)
}

fun ago(time: Long): String {
    val now = System.currentTimeMillis()
    if (now - time < DateUtils.MINUTE_IN_MILLIS) return "Just now"
    return DateUtils.getRelativeTimeSpanString(time, now, DateUtils.MINUTE_IN_MILLIS).toString()
}

fun initials(contact: Contact): String {
    val name = listOf(contact.name.first, contact.name.last).filter(String::isNotBlank)
    val words = name.ifEmpty { contact.title.split(' ').filter(String::isNotBlank).take(2) }
    return words.mapNotNull { word -> word.firstOrNull { it.isLetter() } }.joinToString("").uppercase().ifEmpty { "#" }
}

/** Everyone keeps one colour, so they are easy to find again. */
fun personColor(contact: Contact): Color =
    Color.hsl(contact.title.hashCode().times(31).mod(360).toFloat(), 0.38f, 0.54f)

@Composable
fun Face(contact: Contact, modifier: Modifier = Modifier, size: Dp = 44.dp) {
    Box(
        modifier.size(size).clip(CircleShape).background(personColor(contact)),
        contentAlignment = Alignment.Center,
    ) {
        // Sized with the circle, not with the text size setting, or large text would not fit.
        val text = with(LocalDensity.current) { (size * 0.38f).toSp() }
        Text(initials(contact), color = Color.White, fontSize = text, lineHeight = text, fontWeight = FontWeight.SemiBold)
        if (contact.photo != null) {
            AsyncImage(contact.photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

/** A person in a list. */
@Composable
fun PersonRow(
    contact: Contact,
    detail: String?,
    modifier: Modifier = Modifier,
    title: @Composable () -> Unit = { Text(contact.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    detailLines: Int = 1,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        modifier
            .fillMaxWidth()
            .then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick))
            .padding(horizontal = 16.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Face(contact)
        Column(Modifier.weight(1f)) {
            title()
            if (!detail.isNullOrBlank()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = detailLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing()
    }
}

/** A row in a list of settings or shortcuts. */
@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    detail: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        modifier
            .fillMaxWidth()
            .then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick))
            .padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        trailing()
    }
}

@Composable
fun Card(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    content: @Composable () -> Unit,
) {
    Surface(modifier.fillMaxWidth(), RoundedCornerShape(24.dp), color, content = { Column { content() } })
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    Row(
        modifier.fillMaxWidth().padding(top = 22.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.titleLarge)
        action()
    }
}

/** A quiet line of explanation. */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    text: String,
    modifier: Modifier = Modifier,
    action: @Composable () -> Unit = {},
) {
    Column(
        modifier.fillMaxSize().padding(PaddingValues(horizontal = 40.dp)),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(84.dp).background(MaterialTheme.colorScheme.surfaceContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(38.dp), MaterialTheme.colorScheme.primary)
        }
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        action()
    }
}

/** An icon with its name under it, for the few things to do with someone. */
@Composable
fun LabeledAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val color = MaterialTheme.colorScheme.primary.copy(alpha = if (enabled) 1f else 0.35f)
    Column(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(enabled = enabled, onClickLabel = label, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 11.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = null, Modifier.size(22.dp), tint = color)
        Text(label, style = MaterialTheme.typography.labelMedium, color = color, maxLines = 1)
    }
}

/** Text that can be written where it stands, without a box around it. */
@Composable
fun OpenField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    singleLine: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val color = MaterialTheme.colorScheme.onSurface
    BasicTextField(
        value,
        onChange,
        modifier,
        textStyle = style.copy(color = color),
        singleLine = singleLine,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        decorationBox = { field ->
            Box(contentAlignment = if (style.textAlign == TextAlign.Center) Alignment.TopCenter else Alignment.TopStart) {
                if (value.isEmpty()) Text(placeholder, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
                field()
            }
        },
    )
}

/** A filled box without the line under it. */
@Composable
fun boxColors(container: Color = MaterialTheme.colorScheme.surfaceContainerHigh): TextFieldColors = TextFieldDefaults.colors(
    focusedIndicatorColor = Color.Transparent,
    unfocusedIndicatorColor = Color.Transparent,
    disabledIndicatorColor = Color.Transparent,
    focusedContainerColor = container,
    unfocusedContainerColor = container,
)

/** The dot from the icon, sending out rings while the phone is listening. */
@Composable
fun Listening(active: Boolean, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary
    val phase = if (active) {
        rememberInfiniteTransition(label = "listening").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart),
            label = "ring",
        )
    } else {
        null
    }
    Canvas(modifier) {
        val core = size.minDimension * 0.17f
        val reach = size.minDimension / 2 - core
        // Read here, not in composition, so only the drawing repeats.
        phase?.value?.let { now ->
            for (ring in 0..1) {
                val step = (now + ring / 2f) % 1f
                drawCircle(
                    color.copy(alpha = (1 - step) * 0.55f),
                    radius = core + reach * step,
                    style = Stroke(width = size.minDimension * 0.028f),
                )
            }
        }
        drawCircle(if (active) color else color.copy(alpha = 0.35f), core)
    }
}

/** Keeps scrolled text from running into the clock. */
@Composable
fun TopFade(below: Dp = 12.dp) {
    val color = MaterialTheme.colorScheme.background
    val top = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
    Box(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(color, color.copy(alpha = 0.85f), color.copy(alpha = 0f))))
            .padding(top = top + below),
    )
}

/** Something that may have changed in another app, such as Android's settings. Looked up again on the way back. */
@Composable
fun <T> rememberOnResume(look: () -> T): T {
    var value by remember { mutableStateOf(look()) }
    LifecycleResumeEffect(Unit) {
        value = look()
        onPauseOrDispose { }
    }
    return value
}

@Composable
internal fun Modifier.screenInsets(): Modifier = windowInsetsPadding(WindowInsets.safeDrawing)

@Composable
internal fun Modifier.topBarInsets(): Modifier =
    windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))

@Composable
internal fun Modifier.sideInsets(): Modifier =
    windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
