package tech.extrabox.vibecontacts.data

import tech.extrabox.vibecontacts.vcard.ReceivedCard

/** Why two contacts look like one person, the surest first. Reach is a number or a mail address. */
enum class Clue { NameAndReach, Name, Reach }

/** Contacts that are probably one person. The first one has the name to keep. */
data class Twins(val people: List<Person>, val clue: Clue) {
    /** Sure enough to join together with others in one go. */
    val sure: Boolean get() = clue == Clue.NameAndReach
    val id: String get() = people.map { it.id }.sorted().joinToString(" ")

    /** The reason, for the user to judge. */
    val words: String
        get() {
            val numbers = people.flatMap { person -> person.contact.of(Kind.Phone).map { it.sameness }.distinct() }
            val reach = if (numbers.size > numbers.distinct().size) "number" else "mail address"
            return when (clue) {
                Clue.NameAndReach -> "Same name and $reach"
                Clue.Name -> "Same name"
                Clue.Reach -> "Same $reach"
            }
        }
}

/**
 * Finds people who are in the contacts more than once.
 *
 * Everyone in a [Twins] looks like everyone else in it. Two people who share a phone at home are not
 * joined because someone else is like both of them.
 *
 * @param apart pairs of links the user said are different people
 */
fun twins(people: List<Person>, apart: Set<Set<Long>> = emptySet()): List<Twins> {
    val looks = people.map(::Look)
    val near = HashMap<Pair<Int, Int>, Clue>()
    fun compare(group: List<Int>) {
        for (i in group.indices) for (j in i + 1 until group.size) {
            val pair = group[i] to group[j]
            if (pair in near) continue
            val links = setOfNotNull(people[pair.first].link, people[pair.second].link)
            if (links.size == 2 && links in apart) continue
            clue(looks[pair.first], looks[pair.second], alone = group.size == 2)?.let { near[pair] = it }
        }
    }
    val byName = looks.indices.filter { looks[it].words.isNotEmpty() }.groupBy { looks[it].words }
    val byReach = HashMap<String, MutableList<Int>>()
    looks.forEachIndexed { index, look -> look.reach.forEach { byReach.getOrPut(it) { ArrayList() } += index } }
    byReach.values.filter { it.size in 2..CROWD }.forEach(::compare)
    byName.values.filter { it.size > 1 }.forEach(::compare)

    val group = HashMap<Int, MutableList<Int>>()
    near.entries.sortedWith(compareBy({ it.value }, { it.key.first }, { it.key.second })).forEach { (pair, _) ->
        val one = group.getOrPut(pair.first) { arrayListOf(pair.first) }
        val other = group.getOrPut(pair.second) { arrayListOf(pair.second) }
        if (one === other || one.any { a -> other.any { b -> minOf(a, b) to maxOf(a, b) !in near } }) return@forEach
        one += other
        other.forEach { group[it] = one }
    }
    return group.values.distinctBy { System.identityHashCode(it) }.filter { it.size > 1 }.sortedBy { it.min() }.map { members ->
        val clues = members.flatMap { a -> members.mapNotNull { b -> near[a to b] } }
        // The fullest name says the most. After that, whoever the app already knows something about.
        val order = compareBy<Int>({ -looks[it].words.size }, { -people[it].title.length }, { people[it].link == null }, { people[it].id })
        Twins(members.sortedWith(order).map(people::get), clues.max())
    }.sortedBy { it.clue }
}

/** Who a card is about. [sure] if there is no real doubt. */
data class Likely(val people: List<Person>, val sure: Boolean)

/** Finds the people in the contacts that cards are about, by the same rules as [twins]. */
class Likeness(private val people: List<Person>) {
    private val looks = people.map(::Look)
    private val byName = looks.indices.filter { looks[it].words.isNotEmpty() }.groupBy { looks[it].words }
    private val byReach = HashMap<String, MutableList<Int>>().apply {
        looks.forEachIndexed { index, look -> look.reach.forEach { getOrPut(it) { ArrayList() } += index } }
    }

    fun find(card: ReceivedCard): Likely? {
        val look = Look(Person(Contact(0, "", card.name, card.fallbackName, details = card.details)))
        val clues = HashMap<Int, Clue>()
        byName[look.words].orEmpty().forEach { index -> clue(looks[index], look, alone = false)?.let { clues[index] = it } }
        look.reach.map { byReach[it].orEmpty() }.filter { it.size < CROWD }.forEach { group ->
            group.forEach { index -> clue(looks[index], look, alone = group.size == 1)?.let { clues[index] = it } }
        }
        val best = clues.values.minOrNull() ?: return null
        val found = clues.filterValues { it == best }.keys.sorted()
        val sure = when (best) {
            Clue.NameAndReach -> true
            Clue.Name -> found.size == 1
            // "Maya" for "Maya Lindqvist", but not "Mum".
            Clue.Reach -> found.size == 1 && looks[found[0]].words.let { it.containsAll(look.words) || look.words.containsAll(it) }
        }
        return Likely(found.map(people::get), sure)
    }
}

/** What is compared of one person. */
private class Look(person: Person) {
    private val contact = person.contact
    val birthday = contact.birthday
    val suffix = plain(contact.name.suffix).filter(Char::isLetterOrDigit)
    val words: Set<String> = called(contact)
    val mobiles = contact.of(Kind.Phone).filter { it.type in MOBILE }.map { it.sameness }.toSet()

    /** Numbers and addresses. A short number is an extension or a service, and says nothing about who it is. */
    val reach: Set<String> = contact.of(Kind.Phone).filter { it.value.count(Char::isDigit) >= WHOLE_NUMBER }.map { it.sameness }.toSet() +
        contact.of(Kind.Email).map { it.sameness }
}

private fun called(contact: Contact): Set<String> {
    val name = with(contact.name) { listOf(first, middle, last).filter(String::isNotBlank).joinToString(" ") }
        .ifBlank { contact.of(Kind.Nickname).firstOrNull()?.value.orEmpty() }
        // Without any name Android shows the company, or else a number or address, which is not a name.
        .ifBlank { contact.fallbackName.takeIf { shown -> contact.details.none { it.kind != Kind.Work && it.value == shown } }.orEmpty() }
    return plain(name).split(NOT_A_WORD).filter { word -> word.any(Char::isLetter) }.toSet()
}

/** @param alone whether these two are the only ones with what they share */
private fun clue(a: Look, b: Look, alone: Boolean): Clue? {
    val shared = a.reach.intersect(b.reach)
    // Father and son.
    if (a.suffix != b.suffix && a.suffix.isNotEmpty() && b.suffix.isNotEmpty()) return null
    if (a.words == b.words && a.words.isNotEmpty()) {
        if (shared.isNotEmpty()) return if (a.suffix == b.suffix) Clue.NameAndReach else Clue.Reach
        if (differ(a.birthday, b.birthday)) return null
        // There are many Annas. One word is enough only when nothing speaks against it.
        return Clue.Name.takeIf { a.words.size > 1 || a.reach.isEmpty() || b.reach.isEmpty() }
    }
    if (shared.isEmpty() || differ(a.birthday, b.birthday)) return null
    // "Maya" and "Maya Lindqvist", or a number without a name.
    if (a.words.containsAll(b.words) || b.words.containsAll(a.words)) return Clue.Reach
    // "Mum" and "Ingrid Berg". Other phones and addresses are often shared by a family or an office.
    return Clue.Reach.takeIf { alone && shared.any { it in a.mobiles && it in b.mobiles } }
}

private fun differ(a: Birthday?, b: Birthday?): Boolean =
    a != null && b != null && (a.month != b.month || a.day != b.day || a.year != null && b.year != null && a.year != b.year)

private val NOT_A_WORD = Regex("[^\\p{L}\\p{N}]+")
private val MOBILE = setOf(
    android.provider.ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE,
    android.provider.ContactsContract.CommonDataKinds.Phone.TYPE_WORK_MOBILE,
)
private const val WHOLE_NUMBER = 7

/** A number this many share is a switchboard. */
private const val CROWD = 6
