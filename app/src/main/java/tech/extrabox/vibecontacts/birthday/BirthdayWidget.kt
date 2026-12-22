package tech.extrabox.vibecontacts.birthday

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import tech.extrabox.vibecontacts.MainActivity
import tech.extrabox.vibecontacts.R
import tech.extrabox.vibecontacts.app
import tech.extrabox.vibecontacts.data.Contact
import tech.extrabox.vibecontacts.data.TWO_WEEKS
import tech.extrabox.vibecontacts.data.Upcoming
import tech.extrabox.vibecontacts.data.upcoming
import tech.extrabox.vibecontacts.ui.initials
import tech.extrabox.vibecontacts.ui.personColor

/** Birthdays of the next two weeks on the home screen. */
class BirthdayWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = async(context)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = async(context)

    override fun onEnabled(context: Context) {
        context.app.reminders.plan()
        ContactsWatch.plan(context)
    }

    override fun onDisabled(context: Context) {
        context.app.reminders.plan()
        ContactsWatch.plan(context)
    }

    private fun async(context: Context) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                update(context)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)

        private fun ids(context: Context): IntArray = AppWidgetManager.getInstance(context)
            ?.getAppWidgetIds(ComponentName(context, BirthdayWidget::class.java)) ?: IntArray(0)

        /** Some launchers only add widgets by hand, from their own list. */
        fun canPlace(context: Context): Boolean = AppWidgetManager.getInstance(context)?.isRequestPinAppWidgetSupported == true

        fun place(context: Context) {
            AppWidgetManager.getInstance(context).requestPinAppWidget(ComponentName(context, BirthdayWidget::class.java), null, null)
        }

        fun isPlaced(context: Context): Boolean = ids(context).isNotEmpty()

        suspend fun update(context: Context) {
            val ids = ids(context)
            if (ids.isEmpty()) return
            val people = context.app.people.ready()?.people?.map { it.contact }
            val manager = AppWidgetManager.getInstance(context)
            val today = LocalDate.now()
            for (id in ids) {
                val height = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 180)
                manager.updateAppWidget(id, build(context, people, today, rows = ((height - HEAD_DP) / ROW_DP).coerceIn(1, MOST_ROWS)))
            }
        }

        private fun build(context: Context, people: List<Contact>?, today: LocalDate, rows: Int): RemoteViews {
            val widget = RemoteViews(context.packageName, R.layout.widget_birthdays)
            widget.setOnClickPendingIntent(R.id.widget, open(context, 0, Intent(context, MainActivity::class.java)))
            widget.removeAllViews(R.id.rows)
            val coming = people?.let { upcoming(it, today) }.orEmpty()
            coming.take(rows).forEach { widget.addView(R.id.rows, row(context, it)) }
            val more = coming.size - rows
            widget.setTextViewText(R.id.more, if (more > 0) "+$more" else "")

            widget.setViewVisibility(R.id.empty, if (coming.isEmpty()) View.VISIBLE else View.GONE)
            widget.setTextViewText(
                R.id.empty,
                when {
                    people == null -> "Open VibeContacts to show birthdays here."
                    else -> {
                        val next = upcoming(people, today, days = 366).firstOrNull()
                        "Nobody in the next $TWO_WEEKS days." +
                            if (next == null) "" else "\nNext: ${next.contact.title}, ${DAY.format(next.date)}"
                    }
                },
            )
            return widget
        }

        private fun row(context: Context, upcoming: Upcoming): RemoteViews {
            val (contact, date, days, age) = upcoming
            return RemoteViews(context.packageName, R.layout.widget_birthday).apply {
                setImageViewBitmap(R.id.face, face(context, contact))
                setTextViewText(R.id.name, contact.title)
                setTextViewText(R.id.detail, listOfNotNull(DAY.format(date), age?.let { "turns $it" }).joinToString("  ·  "))
                setTextViewText(R.id.days, if (days == 0) "Today" else if (days == 1) "1 day" else "$days days")
                setOnClickPendingIntent(R.id.row, open(context, contact.id.toInt(), MainActivity.card(context, contact.id)))
            }
        }

        private fun open(context: Context, code: Int, intent: Intent): PendingIntent =
            PendingIntent.getActivity(context, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        /** The picture in a circle, or the initials on the person's colour. */
        private fun face(context: Context, contact: Contact): Bitmap {
            val size = (FACE_DP * context.resources.displayMetrics.density).toInt()
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val middle = size / 2f
            val picture = try {
                contact.photo?.let { uri ->
                    context.contentResolver.openInputStream(Uri.parse(uri))?.use(BitmapFactory::decodeStream)
                }
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            }
            if (picture == null) {
                paint.color = personColor(contact).toArgb()
                canvas.drawCircle(middle, middle, middle, paint)
                paint.color = android.graphics.Color.WHITE
                paint.textAlign = Paint.Align.CENTER
                paint.textSize = size * 0.38f
                paint.typeface = Typeface.DEFAULT_BOLD
                canvas.drawText(initials(contact), middle, middle - (paint.descent() + paint.ascent()) / 2, paint)
            } else {
                val scale = size.toFloat() / minOf(picture.width, picture.height)
                paint.shader = BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                    setLocalMatrix(
                        Matrix().apply {
                            setScale(scale, scale)
                            postTranslate((size - picture.width * scale) / 2, (size - picture.height * scale) / 2)
                        },
                    )
                }
                canvas.drawCircle(middle, middle, middle, paint)
            }
            return bitmap
        }

        private const val HEAD_DP = 52
        private const val ROW_DP = 52
        private const val MOST_ROWS = 7
        private const val FACE_DP = 36
    }
}

/** Runs when contacts change while the app is closed, so the widget does not show an old birthday. */
class ContactsWatch : JobService() {
    private var work: Job? = null

    override fun onStartJob(parameters: JobParameters): Boolean {
        work = CoroutineScope(Dispatchers.Default).launch {
            BirthdayWidget.update(this@ContactsWatch)
            jobFinished(parameters, false)
            // Android watches once. Watching again is up to us.
            plan(this@ContactsWatch)
        }
        return true
    }

    override fun onStopJob(parameters: JobParameters): Boolean {
        work?.cancel()
        return true
    }

    companion object {
        private const val ID = 1
        private const val QUIET_MS = 2_000L
        private const val AT_MOST_MS = 60_000L

        fun plan(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            if (!BirthdayWidget.isPlaced(context) || !context.app.phonebook.mayRead()) {
                jobs.cancel(ID)
                return
            }
            jobs.schedule(
                JobInfo.Builder(ID, ComponentName(context, ContactsWatch::class.java))
                    .addTriggerContentUri(
                        JobInfo.TriggerContentUri(ContactsContract.AUTHORITY_URI, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS),
                    )
                    .setTriggerContentUpdateDelay(QUIET_MS)
                    .setTriggerContentMaxDelay(AT_MOST_MS)
                    .build(),
            )
        }
    }
}
