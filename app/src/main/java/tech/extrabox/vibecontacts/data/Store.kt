package tech.extrabox.vibecontacts.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Build
import androidx.core.content.edit
import java.io.File
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A device whose cards are accepted without asking, recognised by its certificate. */
data class TrustedDevice(val fingerprint: String, val alias: String)

/** Cards that arrived and have not been added or thrown away yet. */
class Waiting(val id: Long, val from: String, val time: Long, val content: ByteArray)

/**
 * What only this app knows: notes, how the user knows people, activity. Android's own note field can
 * be read by every app that may read contacts, so none of this is kept there.
 */
class Store(context: Context, private val scope: CoroutineScope) {
    private val helper = object : SQLiteOpenHelper(context, "vibecontacts.db", null, 2) {
        override fun onConfigure(db: SQLiteDatabase) = db.setForeignKeyConstraintsEnabled(true)

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE link (id INTEGER PRIMARY KEY, contact INTEGER NOT NULL, key TEXT NOT NULL, " +
                    "name TEXT NOT NULL, hints TEXT NOT NULL, how TEXT NOT NULL DEFAULT '')",
            )
            db.execSQL(
                "CREATE TABLE note (id INTEGER PRIMARY KEY, link INTEGER REFERENCES link(id) ON DELETE CASCADE, " +
                    "text TEXT NOT NULL, day INTEGER NOT NULL, written INTEGER NOT NULL)",
            )
            db.execSQL(
                "CREATE TABLE activity (id INTEGER PRIMARY KEY, link INTEGER NOT NULL REFERENCES link(id) ON DELETE CASCADE, " +
                    "deed TEXT NOT NULL, time INTEGER NOT NULL)",
            )
            db.execSQL(
                "CREATE TABLE birthday (link INTEGER NOT NULL REFERENCES link(id) ON DELETE CASCADE, " +
                    "year INTEGER NOT NULL, stage TEXT NOT NULL, PRIMARY KEY (link, year, stage))",
            )
            db.execSQL("CREATE TABLE trusted (fingerprint TEXT PRIMARY KEY, alias TEXT NOT NULL)")
            db.execSQL("CREATE TABLE waiting (id INTEGER PRIMARY KEY, sender TEXT NOT NULL, time INTEGER NOT NULL, content BLOB NOT NULL)")
            db.execSQL("CREATE INDEX note_link ON note(link)")
            db.execSQL("CREATE INDEX activity_link ON activity(link)")
            keepApart(db)
        }

        private fun keepApart(db: SQLiteDatabase) = db.execSQL(
            "CREATE TABLE apart (one INTEGER NOT NULL REFERENCES link(id) ON DELETE CASCADE, " +
                "other INTEGER NOT NULL REFERENCES link(id) ON DELETE CASCADE, PRIMARY KEY (one, other), CHECK (one < other))",
        )

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) keepApart(db)
        }
    }

    private val mutablePrivate = MutableStateFlow(Private())
    val private: StateFlow<Private> = mutablePrivate.asStateFlow()

    private val mutableTrusted = MutableStateFlow<Map<String, TrustedDevice>>(emptyMap())
    val trusted: StateFlow<Map<String, TrustedDevice>> = mutableTrusted.asStateFlow()

    private val mutableWaiting = MutableStateFlow<List<Waiting>>(emptyList())
    val waiting: StateFlow<List<Waiting>> = mutableWaiting.asStateFlow()

    private val writes = Mutex()

    /** Backups leave this file behind, so data without it has come from another phone. */
    private val here = File(context.noBackupFilesDir, "here")

    @Volatile
    var moved: Boolean = !here.exists()
        private set

    init {
        change { }
    }

    fun settled() {
        here.createNewFile()
        moved = false
    }

    private fun change(block: (SQLiteDatabase) -> Unit): Job = scope.launch(Dispatchers.IO) {
        writes.withLock {
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                block(db)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            reload(db)
        }
    }

    private fun <T> SQLiteDatabase.list(sql: String, read: (Cursor) -> T): List<T> =
        rawQuery(sql, null).use { buildList { while (it.moveToNext()) add(read(it)) } }

    private fun reload(db: SQLiteDatabase) {
        mutablePrivate.value = Private(
            links = db.list("SELECT id, contact, key, name, hints, how FROM link") {
                Link(
                    it.getLong(0), it.getLong(1), it.getString(2), it.getString(3),
                    it.getString(4).split('\n').filter(String::isNotEmpty).toSet(), it.getString(5),
                )
            },
            notes = db.list("SELECT id, link, text, day, written FROM note ORDER BY day DESC, written DESC") {
                Note(it.getLong(0), if (it.isNull(1)) null else it.getLong(1), it.getString(2), it.getLong(3), it.getLong(4))
            },
            activity = db.list("SELECT id, link, deed, time FROM activity ORDER BY time DESC LIMIT $KEPT_ACTIVITY") {
                Deed.entries.find { deed -> deed.name == it.getString(2) }
                    ?.let { deed -> Activity(it.getLong(0), it.getLong(1), deed, it.getLong(3)) }
            }.filterNotNull(),
            birthdays = db.list("SELECT link, year, stage FROM birthday") {
                Triple(it.getLong(0), it.getInt(1), Stage.entries.find { stage -> stage.name == it.getString(2) })
            }.groupBy({ it.first to it.second }, { it.third }).mapValues { it.value.filterNotNull().toSet() },
            apart = db.list("SELECT one, other FROM apart") { setOf(it.getLong(0), it.getLong(1)) }.toSet(),
            loaded = true,
        )
        mutableTrusted.value = db.list("SELECT fingerprint, alias FROM trusted") { TrustedDevice(it.getString(0), it.getString(1)) }
            .associateBy { it.fingerprint }
        mutableWaiting.value = db.list("SELECT id, sender, time, content FROM waiting ORDER BY time DESC") {
            Waiting(it.getLong(0), it.getString(1), it.getLong(2), it.getBlob(3))
        }
    }

    /** The link for [contact], made when there is first something to remember. Call inside [change]. */
    private fun SQLiteDatabase.link(contact: Contact): Long {
        rawQuery("SELECT id FROM link WHERE contact = ? AND key = ? ORDER BY id", arrayOf("${contact.id}", contact.key)).use {
            if (it.moveToFirst()) return it.getLong(0)
        }
        rawQuery("SELECT id FROM link WHERE contact = ? ORDER BY id", arrayOf("${contact.id}")).use {
            if (it.moveToFirst()) return it.getLong(0)
        }
        val id = newId()
        insertOrThrow("link", null, contact.linkValues().apply { put("id", id) })
        return id
    }

    private fun Contact.linkValues() = ContentValues().apply {
        put("contact", id)
        put("key", key)
        put("name", title)
        put("hints", hints().joinToString("\n"))
    }

    /** Follows contacts whose id, key or name changed, and brings together what turned out to be one person. */
    fun follow(changed: Map<Long, Contact>, joined: Map<Long, Long>, strangers: Set<Long>) {
        if (changed.isEmpty() && joined.isEmpty() && strangers.isEmpty()) return
        change { db ->
            changed.forEach { (link, contact) -> db.update("link", contact.linkValues(), "id = ?", arrayOf("$link")) }
            joined.forEach { (from, into) ->
                val both = arrayOf<Any>(into, from)
                db.execSQL("UPDATE note SET link = ? WHERE link = ?", both)
                db.execSQL("UPDATE activity SET link = ? WHERE link = ?", both)
                db.execSQL("UPDATE OR IGNORE birthday SET link = ? WHERE link = ?", both)
                val how = bothHows(db.how(into), db.how(from))
                db.update("link", ContentValues().apply { put("how", how) }, "id = ?", arrayOf("$into"))
                db.list("SELECT one, other FROM apart WHERE $from IN (one, other)") { it.getLong(0) + it.getLong(1) - from }
                    .forEach { other -> db.setApart(into, other) }
                db.delete("link", "id = ?", arrayOf("$from"))
            }
            // Their old ids mean other people on this phone.
            strangers.forEach { db.execSQL("UPDATE link SET contact = -id, key = '' WHERE id = ?", arrayOf<Any>(it)) }
        }
    }

    private fun SQLiteDatabase.how(link: Long): String =
        rawQuery("SELECT how FROM link WHERE id = ?", arrayOf("$link")).use { if (it.moveToFirst()) it.getString(0) else "" }

    private fun SQLiteDatabase.setApart(one: Long, other: Long) {
        if (one == other) return
        // Someone may have been deleted meanwhile.
        execSQL(
            "INSERT OR IGNORE INTO apart (one, other) SELECT ?, ? WHERE (SELECT COUNT(*) FROM link WHERE id IN (?, ?)) = 2",
            arrayOf<Any>(minOf(one, other), maxOf(one, other), one, other),
        )
    }

    /** Remembers that these are all different people, or forgets it again. */
    fun keepApart(contacts: List<Contact>, apart: Boolean = true) = change { db ->
        val links = contacts.map { db.link(it) }
        for (i in links.indices) for (j in i + 1 until links.size) {
            if (apart) {
                db.setApart(links[i], links[j])
            } else {
                db.delete("apart", "one = ? AND other = ?", arrayOf("${minOf(links[i], links[j])}", "${maxOf(links[i], links[j])}"))
            }
        }
    }

    /** Puts back what was known about some people, after they were joined and taken apart again. */
    fun putBack(before: Private) = change { db ->
        val ids = before.links.map { it.id }
        before.links.forEach { link ->
            val values = ContentValues().apply {
                put("contact", link.contact)
                put("key", link.key)
                put("name", link.name)
                put("hints", link.hints.joinToString("\n"))
                put("how", link.how)
            }
            if (db.update("link", values, "id = ?", arrayOf("${link.id}")) == 0) {
                db.insertOrThrow("link", null, values.apply { put("id", link.id) })
            }
        }
        before.notes.forEach { db.execSQL("UPDATE note SET link = ? WHERE id = ?", arrayOf<Any?>(it.link, it.id)) }
        before.activity.forEach { db.execSQL("UPDATE activity SET link = ? WHERE id = ?", arrayOf<Any>(it.link, it.id)) }
        ids.forEach { db.execSQL("DELETE FROM birthday WHERE link = $it") }
        before.birthdays.forEach { (key, stages) ->
            stages.forEach { db.execSQL("INSERT INTO birthday (link, year, stage) VALUES (?, ?, ?)", arrayOf<Any>(key.first, key.second, it.name)) }
        }
        ids.forEach { db.execSQL("DELETE FROM apart WHERE $it IN (one, other)") }
        before.apart.forEach { db.setApart(it.min(), it.max()) }
    }

    // region Notes

    /** Saves a note. An empty one is removed. */
    fun putNote(id: Long, contact: Contact?, text: String, day: LocalDate) = change { db ->
        if (text.isBlank()) {
            db.delete("note", "id = ?", arrayOf("$id"))
            return@change
        }
        val values = ContentValues().apply {
            put("text", text.trim())
            put("day", day.toEpochDay())
            if (contact == null) putNull("link") else put("link", db.link(contact))
        }
        if (db.update("note", values, "id = ?", arrayOf("$id")) == 0) {
            values.put("id", id)
            values.put("written", System.currentTimeMillis())
            db.insertOrThrow("note", null, values)
        }
    }

    fun deleteNote(id: Long) = change { it.delete("note", "id = ?", arrayOf("$id")) }

    fun restore(note: Note) = change { db ->
        db.insertWithOnConflict(
            "note",
            null,
            ContentValues().apply {
                put("id", note.id)
                put("link", note.link)
                put("text", note.text)
                put("day", note.day)
                put("written", note.written)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    /** Gives the notes of someone no longer in the contacts to [contact]. */
    fun giveNotes(link: Long, contact: Contact) = change { db ->
        db.execSQL("UPDATE note SET link = ? WHERE link = ?", arrayOf<Any>(db.link(contact), link))
        db.delete("link", "id = ?", arrayOf("$link"))
    }

    // endregion

    fun setHow(contact: Contact, text: String) = change { db ->
        db.update("link", ContentValues().apply { put("how", text.trim()) }, "id = ?", arrayOf("${db.link(contact)}"))
    }

    fun record(contact: Contact, deed: Deed) = change { db ->
        val link = db.link(contact)
        val now = System.currentTimeMillis()
        // Doing the same thing again within the hour is one thing done.
        val same = ContentValues().apply { put("time", now) }
        val last = "id = (SELECT id FROM activity ORDER BY time DESC LIMIT 1) AND link = ? AND deed = ? AND time > ?"
        if (db.update("activity", same, last, arrayOf("$link", deed.name, "${now - HOUR_MS}")) > 0) return@change
        db.insertOrThrow(
            "activity",
            null,
            ContentValues().apply {
                put("id", newId())
                put("link", link)
                put("deed", deed.name)
                put("time", now)
            },
        )
        db.execSQL("DELETE FROM activity WHERE id NOT IN (SELECT id FROM activity ORDER BY time DESC LIMIT $KEPT_ACTIVITY)")
    }

    fun clearActivity() = change { it.delete("activity", null, null) }

    fun mark(contact: Contact, year: Int, stage: Stage) = change { db ->
        db.insertWithOnConflict(
            "birthday",
            null,
            ContentValues().apply {
                put("link", db.link(contact))
                put("year", year)
                put("stage", stage.name)
            },
            SQLiteDatabase.CONFLICT_IGNORE,
        )
        db.delete("birthday", "year < ?", arrayOf("${year - 1}"))
    }

    fun unmark(contact: Contact, year: Int, stage: Stage) = change { db ->
        db.delete("birthday", "link = ? AND year = ? AND stage = ?", arrayOf("${db.link(contact)}", "$year", stage.name))
    }

    /** Calls [then] with the link for [contact], making it if needed. */
    fun withLink(contact: Contact, then: (Long) -> Unit) = change { then(it.link(contact)) }

    /** Forgets everything about someone, once they have been deleted. */
    fun forget(contact: Contact) = change { it.delete("link", "contact = ?", arrayOf("${contact.id}")) }

    // region Nearby

    fun keep(from: String, content: ByteArray) = change { db ->
        db.insertOrThrow(
            "waiting",
            null,
            ContentValues().apply {
                put("id", newId())
                put("sender", from)
                put("time", System.currentTimeMillis())
                put("content", content)
            },
        )
    }

    fun drop(waiting: Waiting) = change { it.delete("waiting", "id = ?", arrayOf("${waiting.id}")) }

    fun trust(device: TrustedDevice) {
        // Takes effect at once: the sender may be about to try again.
        mutableTrusted.update { it + (device.fingerprint to device) }
        change { db ->
            db.insertWithOnConflict(
                "trusted",
                null,
                ContentValues().apply {
                    put("fingerprint", device.fingerprint)
                    put("alias", device.alias)
                },
                SQLiteDatabase.CONFLICT_REPLACE,
            )
        }
    }

    fun distrust(fingerprint: String) {
        mutableTrusted.update { it - fingerprint }
        change { it.delete("trusted", "fingerprint = ?", arrayOf(fingerprint)) }
    }

    // endregion

    companion object {
        private const val KEPT_ACTIVITY = 300
        private const val HOUR_MS = 60 * 60_000L
        private val lastId = AtomicLong(System.currentTimeMillis() * 1000)

        /** Known before anything is saved, so a note can be saved again and again while it is written. */
        fun newId(): Long = lastId.incrementAndGet()
    }
}

data class Settings(
    val deviceName: String,
    /** Keep receiving while the app is closed. */
    val alwaysReady: Boolean,
    val pin: String,
    val remind: Boolean,
    /** How many days before a birthday the first reminder comes. */
    val remindDays: Int,
    val remindHour: Int,
    /** The offer to turn reminders on was answered. */
    val remindAnswered: Boolean,
    val lastNameFirst: Boolean,
    /** The [Link] of the user's own card, or 0. */
    val me: Long,
    /** Duplicates are only mentioned in the settings, not above the list. */
    val twinsHidden: Boolean,
)

class SettingsStore(context: Context) {
    private val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val mutableSettings = MutableStateFlow(
        Settings(
            // VibePhotos uses the phone's name. Two entries with the same name could not be told apart.
            deviceName = preferences.getString("deviceName", null) ?: "${Build.MODEL} (Contacts)",
            alwaysReady = preferences.getBoolean("alwaysReady", false),
            pin = preferences.getString("pin", null).orEmpty(),
            remind = preferences.getBoolean("remind", false),
            remindDays = preferences.getInt("remindDays", 3),
            remindHour = preferences.getInt("remindHour", 9),
            remindAnswered = preferences.getBoolean("remindAnswered", false),
            lastNameFirst = preferences.getBoolean("lastNameFirst", true),
            me = preferences.getLong("me", 0),
            twinsHidden = preferences.getBoolean("twinsHidden", false),
        ),
    )
    val settings: StateFlow<Settings> = mutableSettings.asStateFlow()

    fun update(change: (Settings) -> Settings) {
        mutableSettings.update(change)
        val now = mutableSettings.value
        preferences.edit {
            putString("deviceName", now.deviceName)
            putBoolean("alwaysReady", now.alwaysReady)
            putString("pin", now.pin)
            putBoolean("remind", now.remind)
            putInt("remindDays", now.remindDays)
            putInt("remindHour", now.remindHour)
            putBoolean("remindAnswered", now.remindAnswered)
            putBoolean("lastNameFirst", now.lastNameFirst)
            putLong("me", now.me)
            putBoolean("twinsHidden", now.twinsHidden)
        }
    }
}
