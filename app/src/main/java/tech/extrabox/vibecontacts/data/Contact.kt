package tech.extrabox.vibecontacts.data

import android.provider.ContactsContract.CommonDataKinds.Email as AndroidEmail
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.Phone as AndroidPhone
import android.provider.ContactsContract.CommonDataKinds.Relation as AndroidRelation
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import android.provider.ContactsContract.CommonDataKinds.Website as AndroidWebsite

/** What a number, address or date is for. [code] is Android's own number for it. */
data class Label(val code: Int, val text: String)

/** Android uses 0 for a label the user typed, whatever kind of detail it belongs to. */
const val CUSTOM = 0

/** The kinds of details a card can hold, in the order they are shown. */
enum class Kind(
    val title: String,
    val labels: List<Label> = emptyList(),
    /** The separate boxes of a detail that is more than one line, such as an address. */
    val parts: List<String> = emptyList(),
    /** Whether a card can hold more than one. */
    val many: Boolean = true,
) {
    Work("Work", parts = listOf("Job title", "Company", "Department"), many = false),
    Nickname("Nickname", many = false),
    Phone(
        "Phone",
        listOf(
            Label(AndroidPhone.TYPE_MOBILE, "Mobile"),
            Label(AndroidPhone.TYPE_HOME, "Home"),
            Label(AndroidPhone.TYPE_WORK, "Work"),
            Label(AndroidPhone.TYPE_MAIN, "Main"),
            Label(AndroidPhone.TYPE_WORK_MOBILE, "Work mobile"),
            Label(AndroidPhone.TYPE_FAX_HOME, "Home fax"),
            Label(AndroidPhone.TYPE_FAX_WORK, "Work fax"),
            Label(AndroidPhone.TYPE_PAGER, "Pager"),
            Label(AndroidPhone.TYPE_OTHER, "Other"),
        ),
    ),
    Email(
        "Email",
        listOf(
            Label(AndroidEmail.TYPE_HOME, "Home"),
            Label(AndroidEmail.TYPE_WORK, "Work"),
            Label(AndroidEmail.TYPE_MOBILE, "Mobile"),
            Label(AndroidEmail.TYPE_OTHER, "Other"),
        ),
    ),
    Birthday("Birthday", many = false),
    Address(
        "Address",
        listOf(
            Label(StructuredPostal.TYPE_HOME, "Home"),
            Label(StructuredPostal.TYPE_WORK, "Work"),
            Label(StructuredPostal.TYPE_OTHER, "Other"),
        ),
        parts = listOf("Street", "City", "Region", "Postcode", "Country"),
    ),
    Website(
        "Website",
        listOf(
            Label(AndroidWebsite.TYPE_HOMEPAGE, "Homepage"),
            Label(AndroidWebsite.TYPE_WORK, "Work"),
            Label(AndroidWebsite.TYPE_PROFILE, "Profile"),
            Label(AndroidWebsite.TYPE_BLOG, "Blog"),
            Label(AndroidWebsite.TYPE_HOME, "Home"),
            Label(AndroidWebsite.TYPE_OTHER, "Other"),
        ),
    ),
    Date(
        "Date",
        listOf(Label(Event.TYPE_ANNIVERSARY, "Anniversary"), Label(Event.TYPE_OTHER, "Other")),
    ),
    Relation(
        "Related person",
        listOf(
            Label(AndroidRelation.TYPE_PARTNER, "Partner"),
            Label(AndroidRelation.TYPE_SPOUSE, "Spouse"),
            Label(AndroidRelation.TYPE_CHILD, "Child"),
            Label(AndroidRelation.TYPE_PARENT, "Parent"),
            Label(AndroidRelation.TYPE_MOTHER, "Mother"),
            Label(AndroidRelation.TYPE_FATHER, "Father"),
            Label(AndroidRelation.TYPE_SISTER, "Sister"),
            Label(AndroidRelation.TYPE_BROTHER, "Brother"),
            Label(AndroidRelation.TYPE_FRIEND, "Friend"),
            Label(AndroidRelation.TYPE_RELATIVE, "Relative"),
            Label(AndroidRelation.TYPE_MANAGER, "Manager"),
            Label(AndroidRelation.TYPE_ASSISTANT, "Assistant"),
            Label(AndroidRelation.TYPE_DOMESTIC_PARTNER, "Domestic partner"),
            Label(AndroidRelation.TYPE_REFERRED_BY, "Introduced by"),
        ),
    ),
    Chat("Chat"),
}

/** One line on a card: a number, an address, a birthday. */
data class Detail(
    val kind: Kind,
    val value: String = "",
    /** Filled instead of [value] for kinds with several boxes, in the order of [Kind.parts]. */
    val parts: List<String> = emptyList(),
    val type: Int = kind.labels.firstOrNull()?.code ?: CUSTOM,
    /** The user's own word for it, when [type] is [CUSTOM]. */
    val label: String = "",
    val source: Source = Source.New,
    val primary: Boolean = false,
) {
    /** How it reads on the card. */
    val text: String
        get() = when (kind) {
            Kind.Address -> {
                val (street, city, region, postcode, country) = List(5) { part(it) }
                val place = listOf(city, region, postcode).filter(String::isNotBlank).joinToString(" ")
                listOf(street, place, country).filter(String::isNotBlank).joinToString("\n")
            }
            Kind.Work -> (0..2).map(::part).filter(String::isNotBlank).joinToString(", ")
            else -> value
        }

    /** Like [text], with dates written out. */
    val shown: String
        get() = if (kind == Kind.Birthday || kind == Kind.Date) Birthday.parse(value)?.text ?: value else text

    val labelText: String
        get() = when {
            type == CUSTOM && label.isNotBlank() -> label
            else -> kind.labels.find { it.code == type }?.text ?: kind.title
        }

    val isBlank: Boolean get() = value.isBlank() && parts.all(String::isBlank)

    fun part(index: Int): String = parts.getOrElse(index) { "" }

    /** The same for two details that say the same thing, however they are written. */
    val sameness: String
        get() = when (kind) {
            Kind.Phone -> "$kind " + value.filter { it.isDigit() }.takeLast(9).ifEmpty { value }
            else -> "$kind ${text.lowercase().trim()}"
        }
}

/** Where a detail is kept in Android's contacts. */
sealed interface Source {
    data object New : Source

    /** [locked] if it belongs to another app that does not let anyone change it. */
    data class Row(val id: Long, val raw: Long, val locked: Boolean = false) : Source
}

data class Name(
    val first: String = "",
    val last: String = "",
    val middle: String = "",
    val prefix: String = "",
    val suffix: String = "",
) {
    val full: String get() = listOf(prefix, first, middle, last, suffix).filter(String::isNotBlank).joinToString(" ")
    val isBlank: Boolean get() = full.isBlank()
}

/** A note in Android's own contact storage, where every app that may read contacts can read it. */
data class OpenNote(
    val row: Long,
    val text: String,
    /** The part of the contact it is in. */
    val raw: Long = 0,
    /** It belongs to another app, which would put it back. */
    val locked: Boolean = false,
    /** Rows with the same text, from other parts of a joined contact. */
    val copies: List<Long> = emptyList(),
)

/** A contact as Android keeps it. */
data class Contact(
    val id: Long,
    /** Android's lasting name for the contact. The id can change, for example when accounts sync again. */
    val key: String,
    val name: Name = Name(),
    /** What Android shows when there is no name: the company, or else a number. */
    val fallbackName: String = "",
    val photo: String? = null,
    val details: List<Detail> = emptyList(),
    val openNotes: List<OpenNote> = emptyList(),
    val nameSource: Source = Source.New,
    /** A favourite. Android keeps this, so the phone app shows the same people. */
    val starred: Boolean = false,
    /** Rows that say the same as a detail shown, by the row of that detail. Contacts joined together often have them. */
    val copies: Map<Long, List<Long>> = emptyMap(),
    /** Made of parts that can be taken apart, from several accounts or joined by the user. */
    val joined: Boolean = false,
) {
    val title: String
        get() = name.full
            .ifBlank { of(Kind.Nickname).firstOrNull()?.value.orEmpty() }
            .ifBlank { fallbackName }
            .ifBlank { "No name" }

    val firstName: String get() = name.first.ifBlank { title }

    val birthday: Birthday? by lazy { of(Kind.Birthday).firstNotNullOfOrNull { Birthday.parse(it.value) } }

    fun of(kind: Kind): List<Detail> = details.filter { it.kind == kind }

    /** The number or address to use when the user just presses Call or Mail. */
    fun main(kind: Kind): Detail? = of(kind).let { all -> all.find { it.primary } ?: all.firstOrNull() }
}
