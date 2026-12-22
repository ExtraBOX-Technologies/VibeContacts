package tech.extrabox.vibecontacts.birthday

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import tech.extrabox.vibecontacts.ActActivity
import tech.extrabox.vibecontacts.MainActivity
import tech.extrabox.vibecontacts.R
import tech.extrabox.vibecontacts.app
import tech.extrabox.vibecontacts.data.Deed
import tech.extrabox.vibecontacts.data.Everyone
import tech.extrabox.vibecontacts.data.Kind
import tech.extrabox.vibecontacts.data.Person
import tech.extrabox.vibecontacts.data.Stage
import tech.extrabox.vibecontacts.data.Upcoming
import tech.extrabox.vibecontacts.data.upcoming
import tech.extrabox.vibecontacts.nearby.NearbyService
import tech.extrabox.vibecontacts.ui.shortDay

/** A birthday to remind of now, and which of the two reminders it is. */
data class Reminder(val upcoming: Upcoming, val stage: Stage)

/**
 * What to remind of on [today]. A reminder that was missed because the phone was off comes as soon as
 * it can, and nothing comes twice or after the birthday was ticked off.
 */
fun remindersDue(everyone: Everyone, today: LocalDate, daysBefore: Int): List<Reminder> =
    upcoming(everyone.people.map { it.contact }, today, daysBefore).mapNotNull { upcoming ->
        val stages = everyone.stages(everyone.byId.getValue(upcoming.contact.id), upcoming.date.year)
        val stage = if (upcoming.days == 0) Stage.RemindedOnTheDay else Stage.RemindedBefore
        if (stage in stages || Stage.Done in stages) null else Reminder(upcoming, stage)
    }

class Reminders(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val alarms = context.getSystemService(AlarmManager::class.java)

    init {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Birthdays", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = "A few days before a birthday, and on the day" },
        )
    }

    /** Sets the next look at the birthdays, and the next change of day for the widget. */
    fun plan(now: ZonedDateTime = ZonedDateTime.now()) {
        val settings = context.app.settings.settings.value
        val check = alarm(CHECK)
        if (settings.remind) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next(now, LocalTime.of(settings.remindHour, 0)), check)
        } else {
            alarms.cancel(check)
        }
        // Nobody looks at the widget while the phone sleeps, so this one does not wake it.
        if (BirthdayWidget.isPlaced(context)) alarms.set(AlarmManager.RTC, next(now, LocalTime.of(0, 0, 5)), alarm(NEW_DAY)) else alarms.cancel(alarm(NEW_DAY))
    }

    private fun next(now: ZonedDateTime, time: LocalTime): Long {
        val today = now.with(time)
        return (if (today > now) today else now.toLocalDate().plusDays(1).atTime(time).atZone(ZoneId.systemDefault())).toInstant().toEpochMilli()
    }

    private fun alarm(action: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, DayReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Shows the reminders that are due. */
    suspend fun check() {
        val settings = context.app.settings.settings.value
        if (!settings.remind || !manager.areNotificationsEnabled()) return
        if (LocalTime.now().hour < settings.remindHour) return
        val everyone = context.app.people.ready() ?: return
        for (reminder in remindersDue(everyone, LocalDate.now(), settings.remindDays)) {
            show(reminder, everyone.byId.getValue(reminder.upcoming.contact.id))
            context.app.store.mark(reminder.upcoming.contact, reminder.upcoming.date.year, reminder.stage).join()
        }
    }

    private fun show(reminder: Reminder, person: Person) {
        val (contact, date, days, age) = reminder.upcoming
        val whenIsIt = when (days) {
            0 -> "Birthday today"
            1 -> "Birthday tomorrow"
            in 2..6 -> "Birthday on ${date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.UK)}"
            else -> "Birthday on ${shortDay(date)}"
        }
        val text = listOfNotNull(whenIsIt, age?.let { "turns $it" }, person.how.ifBlank { null }).joinToString("  ·  ")
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_birthday)
            .setColor(context.getColor(R.color.ic_launcher_background))
            .setContentTitle(contact.title)
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(
                PendingIntent.getActivity(
                    context,
                    contact.id.toInt(),
                    MainActivity.card(context, contact.id),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .setAutoCancel(true)
        // "Today" is not true any more tomorrow.
        if (days == 0) builder.setTimeoutAfter(next(ZonedDateTime.now(), LocalTime.MIDNIGHT) - System.currentTimeMillis())
        if (contact.main(Kind.Phone) != null) {
            builder.addAction(0, "Call", ActActivity.pending(context, contact.id, Deed.Call))
            builder.addAction(0, "Message", ActActivity.pending(context, contact.id, Deed.Message))
        } else if (contact.main(Kind.Email) != null) {
            builder.addAction(0, "Mail", ActActivity.pending(context, contact.id, Deed.Mail))
        }
        builder.addAction(0, "Done", DayReceiver.done(context, contact.id, date.year))
        manager.notify(TAG, contact.id.toInt(), builder.build())
    }

    fun dismiss(contact: Long) = manager.cancel(TAG, contact.toInt())

    companion object {
        const val CHECK = "tech.extrabox.vibecontacts.CHECK_BIRTHDAYS"
        const val NEW_DAY = "tech.extrabox.vibecontacts.NEW_DAY"
        private const val CHANNEL = "birthdays"
        private const val TAG = "birthday"
    }
}

/** Everything that happens by the clock, after a restart, or from a notification. */
class DayReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.app
        val action = intent.action ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                when (action) {
                    DONE -> {
                        val contact = intent.getLongExtra(CONTACT, 0)
                        app.reminders.dismiss(contact)
                        app.people.ready()?.byId?.get(contact)?.let {
                            app.store.mark(it.contact, intent.getIntExtra(YEAR, 0), Stage.Done).join()
                            app.store.record(it.contact, Deed.Greeted).join()
                        }
                    }
                    else -> {
                        app.reminders.plan()
                        app.reminders.check()
                        BirthdayWidget.update(context)
                        ContactsWatch.plan(context)
                        val started = action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED
                        if (started && app.settings.settings.value.alwaysReady) NearbyService.start(context)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val DONE = "tech.extrabox.vibecontacts.DONE"
        private const val CONTACT = "contact"
        private const val YEAR = "year"

        fun done(context: Context, contact: Long, year: Int): PendingIntent = PendingIntent.getBroadcast(
            context,
            contact.toInt(),
            Intent(context, DayReceiver::class.java).setAction(DONE).putExtra(CONTACT, contact).putExtra(YEAR, year),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
