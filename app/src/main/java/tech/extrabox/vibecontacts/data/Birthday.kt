package tech.extrabox.vibecontacts.data

import java.time.DateTimeException
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** A day that comes back every year. The year it began is often not known. */
data class Birthday(val month: Int, val day: Int, val year: Int? = null) {
    /** The next time it comes round, which is today if it is today. */
    fun next(today: LocalDate): LocalDate = on(today.year).takeIf { it >= today } ?: on(today.year + 1)

    /** Someone born on 29 February gets the 28th in other years, so nobody is a day late. */
    private fun on(year: Int): LocalDate = LocalDate.of(year, month, minOf(day, YearMonth.of(year, month).lengthOfMonth()))

    fun age(on: LocalDate): Int? = year?.let { on.year - it }?.takeIf { it > 0 }

    /** As Android stores it. */
    val stored: String
        get() = if (year == null) "--%02d-%02d".format(Locale.ROOT, month, day) else "%04d-%02d-%02d".format(Locale.ROOT, year, month, day)

    val text: String
        get() = listOfNotNull("$day", LocalDate.of(2000, month, 1).month.getDisplayName(TextStyle.FULL, Locale.UK), year?.toString())
            .joinToString(" ")

    companion object {
        private val WITH_YEAR = Regex("""(\d{4})-?(\d{1,2})-?(\d{1,2})(?:[T ].*)?""")
        private val WITHOUT_YEAR = Regex("""--(\d{1,2})-?(\d{1,2})(?:[T ].*)?""")

        /** Apple writes this year when there is none. */
        private const val NO_YEAR = 1604

        fun of(month: Int, day: Int, year: Int?): Birthday? = try {
            LocalDate.of(year ?: 2000, month, day)
            Birthday(month, day, year?.takeIf { it != NO_YEAR })
        } catch (_: DateTimeException) {
            null
        }

        fun parse(text: String): Birthday? {
            val value = text.trim()
            WITHOUT_YEAR.matchEntire(value)?.let { match ->
                val (month, day) = match.destructured
                return of(month.toInt(), day.toInt(), null)
            }
            WITH_YEAR.matchEntire(value)?.let { match ->
                val (year, month, day) = match.destructured
                return of(month.toInt(), day.toInt(), year.toInt())
            }
            return null
        }
    }
}

/** A birthday that is near, with everything needed to show it. */
data class Upcoming(val contact: Contact, val date: LocalDate, val days: Int, val age: Int?)

/** Whose birthday comes up within [days], the nearest first. */
fun upcoming(contacts: Collection<Contact>, today: LocalDate, days: Int = TWO_WEEKS): List<Upcoming> = contacts
    .mapNotNull { contact ->
        val birthday = contact.birthday ?: return@mapNotNull null
        val date = birthday.next(today)
        val away = ChronoUnit.DAYS.between(today, date).toInt()
        if (away > days) null else Upcoming(contact, date, away, birthday.age(date))
    }
    .sortedWith(compareBy({ it.days }, { it.contact.title.lowercase() }))

const val TWO_WEEKS = 14

fun daysAway(days: Int): String = when (days) {
    0 -> "Today"
    1 -> "Tomorrow"
    else -> "In $days days"
}
