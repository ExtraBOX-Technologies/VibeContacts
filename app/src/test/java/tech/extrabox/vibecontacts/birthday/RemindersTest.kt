package tech.extrabox.vibecontacts.birthday

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test
import tech.extrabox.vibecontacts.data.Contact
import tech.extrabox.vibecontacts.data.Detail
import tech.extrabox.vibecontacts.data.Everyone
import tech.extrabox.vibecontacts.data.Kind
import tech.extrabox.vibecontacts.data.Name
import tech.extrabox.vibecontacts.data.Person
import tech.extrabox.vibecontacts.data.Stage

class RemindersTest {
    private val birthday = LocalDate.of(2027, 1, 2)
    private val person = Person(Contact(1, "k", Name("Jonas"), details = listOf(Detail(Kind.Birthday, "1979-01-02"))), link = 5)

    private fun due(today: LocalDate, vararg done: Stage): List<Stage> {
        val everyone = Everyone(
            loaded = true,
            people = listOf(person),
            byId = mapOf(1L to person),
            birthdays = mapOf((5L to 2027) to done.toSet()),
        )
        return remindersDue(everyone, today, 3).map { it.stage }
    }

    @Test
    fun remindsBeforeAndOnTheDay() {
        assertEquals(emptyList<Stage>(), due(birthday.minusDays(4)))
        assertEquals(listOf(Stage.RemindedBefore), due(birthday.minusDays(3)))
        assertEquals(listOf(Stage.RemindedOnTheDay), due(birthday, Stage.RemindedBefore))
        assertEquals(emptyList<Stage>(), due(birthday.plusDays(1)))
    }

    @Test
    fun aMissedReminderComesLate() = assertEquals(listOf(Stage.RemindedBefore), due(birthday.minusDays(1)))

    @Test
    fun nothingComesTwice() {
        assertEquals(emptyList<Stage>(), due(birthday.minusDays(2), Stage.RemindedBefore))
        assertEquals(emptyList<Stage>(), due(birthday, Stage.RemindedBefore, Stage.RemindedOnTheDay))
    }

    @Test
    fun nothingComesAfterTickingItOff() {
        assertEquals(emptyList<Stage>(), due(birthday.minusDays(3), Stage.Done))
        assertEquals(emptyList<Stage>(), due(birthday, Stage.Done))
    }
}
