package tech.extrabox.vibecontacts.data

import android.Manifest
import android.accounts.Account
import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.OperationApplicationException
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.RemoteException
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.Im
import android.provider.ContactsContract.CommonDataKinds.Nickname
import android.provider.ContactsContract.CommonDataKinds.Organization
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.Relation
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import android.provider.ContactsContract.CommonDataKinds.Website
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.RawContacts
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What a contact should become. */
data class Draft(
    val name: Name,
    val details: List<Detail>,
    val photo: PhotoChange = PhotoChange.Keep,
    /** [Name.first] holds a whole name, for Android to take apart. */
    val wholeName: Boolean = false,
) {
    val isBlank: Boolean get() = name.isBlank && details.all { it.isBlank } && photo !is PhotoChange.Set
}

sealed interface PhotoChange {
    data object Keep : PhotoChange

    data object Remove : PhotoChange

    class Set(val jpeg: ByteArray) : PhotoChange
}

sealed interface Saved {
    data class Done(val contact: Long) : Saved

    /** Android let the app read contacts but not change them, as Contact Scopes on GrapheneOS does. */
    data object Refused : Saved
}

/** Contacts that became one: what it is now, what they were, and the parts of each. */
class Joined(val contact: Long, val before: List<Long>, val parts: List<List<Long>>)

/** The contacts in Android's own storage, which the phone and messaging apps use too. */
@OptIn(FlowPreview::class)
class Phonebook(private val context: Context, private val scope: CoroutineScope) {
    private val resolver: ContentResolver = context.contentResolver
    private val mutableContacts = MutableStateFlow<List<Contact>?>(null)

    /** Null until they have been read, and while the app may not read them. */
    val contacts: StateFlow<List<Contact>?> = mutableContacts.asStateFlow()

    private val asked = MutableStateFlow(0)
    private val reading = Mutex()
    private var watching = false

    init {
        scope.launch(Dispatchers.IO) { asked.debounce { if (it == 0) 0L else SETTLE_MS }.collect { load() } }
    }

    fun mayRead() = has(Manifest.permission.READ_CONTACTS)

    fun mayWrite() = has(Manifest.permission.WRITE_CONTACTS)

    private fun has(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** Reads again soon. Many calls in a row lead to one reading. */
    fun refresh() = asked.update { it + 1 }

    private fun watch() {
        if (watching) return
        watching = true
        val observer = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) = refresh()
        }
        resolver.registerContentObserver(ContactsContract.AUTHORITY_URI, true, observer)
    }

    // region Reading

    /** Reads everything now, and returns it. */
    suspend fun load(): List<Contact>? = withContext(Dispatchers.IO) {
        reading.withLock {
            mutableContacts.value = try {
                if (mayRead()) {
                    watch()
                    read()
                } else {
                    null
                }
            } catch (_: SecurityException) {
                // Permission can go away between asking and reading.
                null
            }
            mutableContacts.value
        }
    }

    private class Reading(
        val id: Long,
        val key: String,
        val fallbackName: String,
        val photo: String?,
        val nameRaw: Long,
        val starred: Boolean,
    ) {
        var name: Name? = null
        var nameSource: Source = Source.New
        val details = ArrayList<Detail>()
        val openNotes = ArrayList<OpenNote>()
        val parts = HashSet<Long>()
    }

    private fun read(): List<Contact> {
        val contacts = LinkedHashMap<Long, Reading>()
        resolver.query(Contacts.CONTENT_URI, CONTACT_COLUMNS, null, null, null)?.use {
            while (it.moveToNext()) {
                val id = it.getLong(0)
                contacts[id] = Reading(id, it.getString(1).orEmpty(), it.getString(2).orEmpty(), it.getString(3), it.getLong(4), it.getInt(5) != 0)
            }
        }
        val lockedRows = lockedRows()
        val types = MIME_TYPES.joinToString(",") { "?" }
        resolver.query(Data.CONTENT_URI, DATA_COLUMNS, "${Data.MIMETYPE} IN ($types)", MIME_TYPES, Data._ID)?.use {
            while (it.moveToNext()) {
                val contact = contacts[it.getLong(CONTACT)] ?: continue
                contact.parts += it.getLong(RAW)
                read(it, contact, locked = it.getLong(RAW) in lockedRows)
            }
        }
        return contacts.values.map { contact ->
            // The same number often comes from several accounts. The one that can be changed wins.
            val same = contact.details.sortedBy { (it.source as Source.Row).locked }.groupBy { it.sameness }.values
            Contact(
                id = contact.id,
                key = contact.key,
                name = contact.name ?: Name(),
                fallbackName = contact.fallbackName,
                photo = contact.photo,
                details = same.map { it.first().copy(primary = it.any(Detail::primary)) }.sortedWith(compareBy({ it.kind }, { !it.primary })),
                openNotes = contact.openNotes.sortedBy { it.locked }.groupBy { it.text.trim() }.values.map { notes ->
                    notes.first().copy(copies = notes.drop(1).map { it.row })
                },
                nameSource = contact.nameSource,
                starred = contact.starred,
                joined = contact.parts.size > 1,
                copies = same.filter { it.size > 1 }.associate { rows ->
                    val sources = rows.map { it.source as Source.Row }
                    sources.first().id to sources.drop(1).filterNot { it.locked }.map { it.id }
                },
            )
        }
    }

    private fun read(row: Cursor, contact: Reading, locked: Boolean) {
        fun data(number: Int): String = row.getString(FIRST_DATA + number - 1).orEmpty()
        val source = Source.Row(row.getLong(0), row.getLong(RAW), locked)
        val type = data(2).toIntOrNull() ?: CUSTOM
        val primary = row.getInt(PRIMARY) != 0
        fun plain(kind: Kind) = Detail(kind, data(1), emptyList(), type, data(3), source, primary)

        val detail = when (row.getString(MIME)) {
            StructuredName.CONTENT_ITEM_TYPE -> {
                if (contact.name == null || source.raw == contact.nameRaw) {
                    val name = Name(first = data(2), last = data(3), middle = data(5), prefix = data(4), suffix = data(6))
                    contact.name = if (name.isBlank) Name(first = data(1)) else name
                    contact.nameSource = source
                }
                return
            }
            ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE -> {
                if (data(1).isNotBlank()) contact.openNotes += OpenNote(source.id, data(1), source.raw, locked)
                return
            }
            Organization.CONTENT_ITEM_TYPE -> Detail(Kind.Work, parts = listOf(data(4), data(1), data(5)), source = source)
            Nickname.CONTENT_ITEM_TYPE -> Detail(Kind.Nickname, data(1), source = source)
            Phone.CONTENT_ITEM_TYPE -> plain(Kind.Phone)
            Email.CONTENT_ITEM_TYPE -> plain(Kind.Email)
            Website.CONTENT_ITEM_TYPE -> plain(Kind.Website)
            Relation.CONTENT_ITEM_TYPE -> plain(Kind.Relation)
            Event.CONTENT_ITEM_TYPE ->
                if (type == Event.TYPE_BIRTHDAY) Detail(Kind.Birthday, data(1), source = source) else plain(Kind.Date)
            StructuredPostal.CONTENT_ITEM_TYPE -> {
                // Street, post box and neighbourhood share one box here.
                val street = listOf(data(4), data(5), data(6)).filter(String::isNotBlank).joinToString("\n")
                val parts = listOf(street, data(7), data(8), data(9), data(10))
                plain(Kind.Address).copy(value = "", parts = if (parts.all(String::isBlank)) listOf(data(1)) else parts)
            }
            Im.CONTENT_ITEM_TYPE -> Detail(Kind.Chat, data(1), type = CUSTOM, label = data(6).ifBlank { "Chat" }, source = source)
            else -> return
        }
        if (!detail.isBlank) contact.details += detail
    }

    /** The rows that can't be changed here. Android gives the account only for a whole row, not for each detail. */
    private fun lockedRows(): Set<Long> {
        val fixed = fixedAccounts().toTypedArray()
        if (fixed.isEmpty()) return emptySet()
        val rows = HashSet<Long>()
        val which = "${RawContacts.ACCOUNT_TYPE} IN (${fixed.joinToString(",") { "?" }})"
        resolver.query(RawContacts.CONTENT_URI, arrayOf(RawContacts._ID), which, fixed, null)?.use {
            while (it.moveToNext()) rows += it.getLong(0)
        }
        return rows
    }

    /** Accounts whose contacts belong to an app, such as a messenger, and would be put back if changed. */
    private fun fixedAccounts(): Set<String> = ContentResolver.getSyncAdapterTypes()
        .filter { it.authority == ContactsContract.AUTHORITY && !it.supportsUploading() }
        .map { it.accountType }
        .toSet()

    /** The picture in full, as it is stored. */
    suspend fun photo(contact: Contact): ByteArray? = withContext(Dispatchers.IO) {
        val uri = contact.photo ?: return@withContext null
        try {
            resolver.openInputStream(Uri.parse(uri))?.use { it.readBytes() }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    // endregion
    // region Writing

    suspend fun create(draft: Draft): Saved = write { insert(draft, accountForNew()) }

    /** Adds many, reading the contacts again only at the end. Returns what became of each. */
    suspend fun createAll(drafts: List<Draft>): List<Saved> {
        val results = ArrayList<Saved>()
        write {
            val account = accountForNew()
            drafts.forEach { results += insert(it, account) }
            Saved.Done(0)
        }
        return List(drafts.size) { results.getOrElse(it) { Saved.Refused } }
    }

    private fun insert(draft: Draft, account: Account?): Saved {
        val operations = arrayListOf(newRawContact(account))
        fun add(values: ContentValues) {
            operations += ContentProviderOperation.newInsert(Data.CONTENT_URI)
                .withValueBackReference(Data.RAW_CONTACT_ID, 0).withValues(values).build()
        }
        when {
            draft.name.isBlank -> Unit
            draft.wholeName -> add(values(StructuredName.CONTENT_ITEM_TYPE, StructuredName.DISPLAY_NAME to draft.name.first))
            else -> add(draft.name.values())
        }
        draft.details.filterNot { it.isBlank }.forEach { add(it.values()) }
        val raw = resolver.applyBatch(ContactsContract.AUTHORITY, operations).firstOrNull()?.uri
            ?.let(ContentUris::parseId) ?: return Saved.Refused
        put(draft.photo, raw)
        return contactOf(raw)?.let(Saved::Done) ?: Saved.Refused
    }

    suspend fun save(before: Contact, after: Draft): Saved = write {
        val operations = ArrayList<ContentProviderOperation>()
        val inserts = ArrayList<ContentValues>()
        val name = before.nameSource
        if (after.name != before.name) {
            // Joined contacts have several names. This is the one to show.
            val values = after.name.values().apply { put(Data.IS_SUPER_PRIMARY, 1) }
            if (name is Source.Row && !name.locked) operations += update(name.id, values) else inserts += values
        }
        val kept = after.details.filterNot { it.isBlank }.associateBy { (it.source as? Source.Row)?.id }
        for (detail in before.details) {
            val row = detail.source as? Source.Row ?: continue
            if (row.locked) continue
            val now = kept[row.id]
            // Or the old one would show up again from the other half of a joined contact.
            if (now != detail) before.copies[row.id].orEmpty().mapTo(operations) { ContentProviderOperation.newDelete(row(it)).build() }
            when {
                now == null -> operations += ContentProviderOperation.newDelete(row(row.id)).build()
                now != detail -> operations += update(row.id, now.values())
            }
        }
        after.details.filter { it.source is Source.New && !it.isBlank }.mapTo(inserts) { it.values() }

        if (inserts.isEmpty() && operations.isEmpty() && after.photo is PhotoChange.Keep) return@write Saved.Done(before.id)
        var raw = rawContactFor(before)
        if (raw == null) {
            // Every part belongs to another app. The change goes beside it, joined to the same contact.
            raw = resolver.applyBatch(ContactsContract.AUTHORITY, arrayListOf(newRawContact(accountForNew()))).firstOrNull()?.uri
                ?.let(ContentUris::parseId) ?: return@write Saved.Refused
            together(rawContactsOf(before.id) + raw)
        }
        inserts.forEach { values ->
            operations += ContentProviderOperation.newInsert(Data.CONTENT_URI)
                .withValue(Data.RAW_CONTACT_ID, raw).withValues(values).build()
        }
        val results = if (operations.isEmpty()) emptyArray() else resolver.applyBatch(ContactsContract.AUTHORITY, operations)
        if (operations.isNotEmpty() && results.none { it.uri != null || (it.count ?: 0) > 0 }) return@write Saved.Refused
        if (!put(after.photo, raw) && operations.isEmpty()) return@write Saved.Refused
        contactOf(raw)?.let(Saved::Done) ?: Saved.Refused
    }

    /**
     * Makes one contact of each group, the way Android does it itself for the same person in two accounts.
     * Every part stays as it is, so nothing is lost and it can be undone. The first of a group gives the name.
     */
    suspend fun join(groups: List<List<Contact>>): List<Joined> {
        val joined = ArrayList<Joined>()
        write {
            groups.forEach { group ->
                val parts = group.map { rawContactsOf(it.id) }.filter { it.isNotEmpty() }
                if (parts.size < 2) return@forEach
                (group.first().nameSource as? Source.Row)?.let {
                    resolver.update(row(it.id), ContentValues().apply { put(Data.IS_SUPER_PRIMARY, 1) }, null, null)
                }
                together(parts.flatten())
                val now = parts.map { contactOf(it.first()) }.distinct().singleOrNull() ?: return@forEach
                joined += Joined(now, group.map { it.id }, parts)
            }
            Saved.Done(0)
        }
        return joined
    }

    /** Takes apart what [join] put together. */
    suspend fun separate(joined: List<Joined>): Boolean {
        val done = write {
            joined.forEach { one ->
                val between = one.parts.indices.flatMap { a -> (a + 1 until one.parts.size).flatMap { b -> one.parts[a].flatMap { x -> one.parts[b].map { y -> x to y } } } }
                except(between, ContactsContract.AggregationExceptions.TYPE_KEEP_SEPARATE)
            }
            Saved.Done(0)
        }
        return done is Saved.Done
    }

    /** Makes a contact of every part of this one. Returns them, or nothing if Android refused. */
    suspend fun takeApart(contact: Contact): List<Contact> {
        var now = emptySet<Long>()
        write {
            val raws = rawContactsOf(contact.id)
            except(pairs(raws), ContactsContract.AggregationExceptions.TYPE_KEEP_SEPARATE)
            now = raws.mapNotNull(::contactOf).toSet()
            Saved.Done(0)
        }
        return contacts.value.orEmpty().filter { it.id in now }.takeIf { it.size > 1 }.orEmpty()
    }

    suspend fun delete(contact: Contact): Boolean {
        val done = write {
            val gone = resolver.delete(Contacts.getLookupUri(contact.id, contact.key), null, null)
            if (gone > 0) Saved.Done(contact.id) else Saved.Refused
        }
        return done is Saved.Done
    }

    /** Makes someone a favourite, or no longer one. Returns whether Android allowed it. */
    suspend fun star(contact: Contact, starred: Boolean): Boolean {
        val done = write {
            val values = ContentValues().apply { put(Contacts.STARRED, if (starred) 1 else 0) }
            if (resolver.update(ContentUris.withAppendedId(Contacts.CONTENT_URI, contact.id), values, null, null) > 0) Saved.Done(contact.id) else Saved.Refused
        }
        return done is Saved.Done
    }

    /**
     * Gives people without a photo one. Returns the parts that got it, which [removePhotos] takes.
     * One at a time, as Android prepares each picture.
     */
    suspend fun addPhotos(photos: List<Pair<Contact, () -> ByteArray?>>, progress: (Int) -> Unit): List<Long> {
        val added = ArrayList<Long>()
        write {
            photos.forEachIndexed { index, (contact, read) ->
                progress(index)
                val raw = rawContactFor(contact) ?: return@forEachIndexed
                val jpeg = read() ?: return@forEachIndexed
                if (put(PhotoChange.Set(jpeg), raw)) added += raw
            }
            Saved.Done(0)
        }
        return added
    }

    suspend fun removePhotos(raws: List<Long>) = write {
        raws.forEach { put(PhotoChange.Remove, it) }
        Saved.Done(0)
    }

    suspend fun deleteOpenNote(note: OpenNote): Boolean = write {
        val gone = (listOf(note.row) + note.copies).map { resolver.delete(row(it), null, null) }
        if (gone.all { it > 0 }) Saved.Done(0) else Saved.Refused
    } is Saved.Done

    /** Changes a note where it is. Returns whether that was possible. */
    suspend fun changeOpenNote(note: OpenNote, text: String): Boolean {
        if (note.locked) return false
        return write {
            val values = ContentValues().apply { put(ContactsContract.CommonDataKinds.Note.NOTE, text.trim()) }
            if (resolver.update(row(note.row), values, null, null) > 0) {
                note.copies.forEach { resolver.delete(row(it), null, null) }
                Saved.Done(0)
            } else {
                Saved.Refused
            }
        } is Saved.Done
    }

    /** Puts a deleted note back. */
    suspend fun restoreOpenNote(note: OpenNote): Boolean = write {
        val values = values(ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE, ContactsContract.CommonDataKinds.Note.NOTE to note.text)
        if (resolver.insert(Data.CONTENT_URI, values.apply { put(Data.RAW_CONTACT_ID, note.raw) }) != null) Saved.Done(0) else Saved.Refused
    } is Saved.Done

    private suspend fun write(block: () -> Saved): Saved = withContext(Dispatchers.IO) {
        if (!mayWrite()) return@withContext Saved.Refused
        val saved = try {
            block()
        } catch (_: RemoteException) {
            Saved.Refused
        } catch (_: OperationApplicationException) {
            Saved.Refused
        } catch (_: RuntimeException) {
            // Android hands on whatever the contacts storage threw. How it turns down an app that only
            // has Contact Scopes is not documented, so every refusal counts.
            Saved.Refused
        }
        load()
        saved
    }

    private fun row(id: Long): Uri = ContentUris.withAppendedId(Data.CONTENT_URI, id)

    private fun update(id: Long, values: ContentValues) =
        ContentProviderOperation.newUpdate(row(id)).withValues(values).build()

    private fun newRawContact(account: Account?) = ContentProviderOperation.newInsert(RawContacts.CONTENT_URI)
        .withValue(RawContacts.ACCOUNT_NAME, account?.name)
        .withValue(RawContacts.ACCOUNT_TYPE, account?.type)
        .build()

    private fun rawContactsOf(contact: Long): List<Long> = resolver.query(
        RawContacts.CONTENT_URI,
        arrayOf(RawContacts._ID),
        "${RawContacts.CONTACT_ID} = ? AND ${RawContacts.DELETED} = 0",
        arrayOf("$contact"),
        RawContacts._ID,
    )?.use { buildList { while (it.moveToNext()) add(it.getLong(0)) } }.orEmpty()

    private fun together(raws: List<Long>) = except(pairs(raws), ContactsContract.AggregationExceptions.TYPE_KEEP_TOGETHER)

    private fun pairs(raws: List<Long>) = raws.indices.flatMap { a -> (a + 1 until raws.size).map { b -> raws[a] to raws[b] } }

    /** Tells Android which parts are one person, or are not, whatever it would think itself. */
    private fun except(pairs: List<Pair<Long, Long>>, type: Int) {
        pairs.chunked(BATCH).forEach { some ->
            resolver.applyBatch(
                ContactsContract.AUTHORITY,
                some.mapTo(ArrayList()) { (one, other) ->
                    ContentProviderOperation.newUpdate(ContactsContract.AggregationExceptions.CONTENT_URI)
                        .withValue(ContactsContract.AggregationExceptions.TYPE, type)
                        .withValue(ContactsContract.AggregationExceptions.RAW_CONTACT_ID1, one)
                        .withValue(ContactsContract.AggregationExceptions.RAW_CONTACT_ID2, other)
                        .build()
                },
            )
        }
    }

    private fun contactOf(raw: Long): Long? = resolver
        .query(ContentUris.withAppendedId(RawContacts.CONTENT_URI, raw), arrayOf(RawContacts.CONTACT_ID), null, null, null)
        ?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }

    /** The part of a contact that new details go into: where its name is, if that can be changed. */
    private fun rawContactFor(contact: Contact): Long? {
        (contact.nameSource as? Source.Row)?.takeUnless { it.locked }?.let { return it.raw }
        val fixed = fixedAccounts()
        return resolver.query(
            RawContacts.CONTENT_URI,
            arrayOf(RawContacts._ID, RawContacts.ACCOUNT_TYPE),
            "${RawContacts.CONTACT_ID} = ? AND ${RawContacts.DELETED} = 0",
            arrayOf("${contact.id}"),
            null,
        )?.use {
            var found: Long? = null
            while (found == null && it.moveToNext()) if (it.getString(1) !in fixed) found = it.getLong(0)
            found
        }
    }

    /**
     * Where new contacts go: the account chosen in Android's settings, or else where most of the
     * contacts already are. Null is the phone itself.
     */
    private fun accountForNew(): Account? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            val chosen = RawContacts.DefaultAccount.getDefaultAccountForNewContacts(resolver)
            if (chosen.state == RawContacts.DefaultAccount.DefaultAccountAndState.DEFAULT_ACCOUNT_STATE_LOCAL) return null
            if (chosen.state == RawContacts.DefaultAccount.DefaultAccountAndState.DEFAULT_ACCOUNT_STATE_CLOUD) return chosen.account
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            @Suppress("DEPRECATION")
            ContactsContract.Settings.getDefaultAccount(resolver)?.let { return it }
        }
        val fixed = fixedAccounts()
        val counts = HashMap<Account?, Int>()
        resolver.query(RawContacts.CONTENT_URI, arrayOf(RawContacts.ACCOUNT_NAME, RawContacts.ACCOUNT_TYPE), "${RawContacts.DELETED} = 0", null, null)?.use {
            while (it.moveToNext()) {
                val name = it.getString(0)
                val type = it.getString(1)
                if (type in fixed || type?.contains("sim", ignoreCase = true) == true) continue
                val account = if (name.isNullOrEmpty() || type.isNullOrEmpty()) null else Account(name, type)
                counts[account] = (counts[account] ?: 0) + 1
            }
        }
        return counts.maxByOrNull { it.value }?.key
    }

    /** Whether the picture was changed as asked. */
    private fun put(photo: PhotoChange, raw: Long): Boolean {
        val uri = Uri.withAppendedPath(ContentUris.withAppendedId(RawContacts.CONTENT_URI, raw), RawContacts.DisplayPhoto.CONTENT_DIRECTORY)
        return when (photo) {
            PhotoChange.Keep -> true
            PhotoChange.Remove -> resolver.delete(
                Data.CONTENT_URI,
                "${Data.RAW_CONTACT_ID} = ? AND ${Data.MIMETYPE} = ?",
                arrayOf("$raw", ContactsContract.CommonDataKinds.Photo.CONTENT_ITEM_TYPE),
            ) > 0
            is PhotoChange.Set -> try {
                val file = resolver.openAssetFileDescriptor(uri, "rw") ?: return false
                file.use { it.createOutputStream().use { out -> out.write(photo.jpeg) } }
                waitForPhoto(raw)
            } catch (_: IOException) {
                false
            }
        }
    }

    /** Android makes the picture ready after the file is closed, and says nothing when it is done. */
    private fun waitForPhoto(raw: Long): Boolean {
        repeat(PHOTO_CHECKS) {
            val there = resolver.query(
                Data.CONTENT_URI,
                arrayOf(Data._ID),
                "${Data.RAW_CONTACT_ID} = ? AND ${Data.MIMETYPE} = ? AND ${ContactsContract.CommonDataKinds.Photo.PHOTO_FILE_ID} IS NOT NULL",
                arrayOf("$raw", ContactsContract.CommonDataKinds.Photo.CONTENT_ITEM_TYPE),
                null,
            )?.use { it.count > 0 } == true
            if (there) return true
            Thread.sleep(PHOTO_CHECK_MS)
        }
        return false
    }

    // endregion

    private companion object {
        const val SETTLE_MS = 250L
        const val PHOTO_CHECKS = 100
        const val PHOTO_CHECK_MS = 20L

        /** Android takes no more than 500 changes in one go. */
        const val BATCH = 400

        val CONTACT_COLUMNS = arrayOf(
            Contacts._ID,
            Contacts.LOOKUP_KEY,
            Contacts.DISPLAY_NAME_PRIMARY,
            Contacts.PHOTO_URI,
            Contacts.NAME_RAW_CONTACT_ID,
            Contacts.STARRED,
        )

        const val CONTACT = 1
        const val RAW = 2
        const val MIME = 3
        const val PRIMARY = 4
        const val FIRST_DATA = 5
        val DATA_COLUMNS = arrayOf(
            Data._ID, Data.CONTACT_ID, Data.RAW_CONTACT_ID, Data.MIMETYPE, Data.IS_SUPER_PRIMARY,
            Data.DATA1, Data.DATA2, Data.DATA3, Data.DATA4, Data.DATA5,
            Data.DATA6, Data.DATA7, Data.DATA8, Data.DATA9, Data.DATA10,
        )

        val MIME_TYPES = arrayOf(
            StructuredName.CONTENT_ITEM_TYPE,
            Organization.CONTENT_ITEM_TYPE,
            Nickname.CONTENT_ITEM_TYPE,
            Phone.CONTENT_ITEM_TYPE,
            Email.CONTENT_ITEM_TYPE,
            Event.CONTENT_ITEM_TYPE,
            StructuredPostal.CONTENT_ITEM_TYPE,
            Website.CONTENT_ITEM_TYPE,
            Relation.CONTENT_ITEM_TYPE,
            Im.CONTENT_ITEM_TYPE,
            ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE,
        )
    }
}

private fun values(type: String, vararg data: Pair<String, Any?>) = ContentValues().apply {
    put(Data.MIMETYPE, type)
    data.forEach { (column, value) ->
        when (value) {
            is Int -> put(column, value)
            else -> put(column, (value as String?)?.trim()?.ifEmpty { null })
        }
    }
}

private fun Name.values() = values(
    StructuredName.CONTENT_ITEM_TYPE,
    StructuredName.GIVEN_NAME to first,
    StructuredName.FAMILY_NAME to last,
    StructuredName.MIDDLE_NAME to middle,
    StructuredName.PREFIX to prefix,
    StructuredName.SUFFIX to suffix,
)

private fun Detail.values(): ContentValues {
    fun plain(type: String) = values(type, Data.DATA1 to value, Data.DATA2 to this.type, Data.DATA3 to label)
    return when (kind) {
        Kind.Work -> values(
            Organization.CONTENT_ITEM_TYPE,
            Organization.TITLE to part(0),
            Organization.COMPANY to part(1),
            Organization.DEPARTMENT to part(2),
            Organization.TYPE to Organization.TYPE_WORK,
        )
        Kind.Nickname -> values(Nickname.CONTENT_ITEM_TYPE, Nickname.NAME to value, Nickname.TYPE to Nickname.TYPE_DEFAULT)
        Kind.Phone -> plain(Phone.CONTENT_ITEM_TYPE)
        Kind.Email -> plain(Email.CONTENT_ITEM_TYPE)
        Kind.Website -> plain(Website.CONTENT_ITEM_TYPE)
        Kind.Relation -> plain(Relation.CONTENT_ITEM_TYPE)
        Kind.Date -> plain(Event.CONTENT_ITEM_TYPE)
        Kind.Birthday -> values(Event.CONTENT_ITEM_TYPE, Event.START_DATE to value, Event.TYPE to Event.TYPE_BIRTHDAY)
        Kind.Address -> values(
            StructuredPostal.CONTENT_ITEM_TYPE,
            StructuredPostal.TYPE to type,
            StructuredPostal.LABEL to label,
            StructuredPostal.STREET to part(0),
            StructuredPostal.POBOX to "",
            StructuredPostal.NEIGHBORHOOD to "",
            StructuredPostal.CITY to part(1),
            StructuredPostal.REGION to part(2),
            StructuredPostal.POSTCODE to part(3),
            StructuredPostal.COUNTRY to part(4),
        )
        Kind.Chat -> values(
            Im.CONTENT_ITEM_TYPE,
            Im.DATA to value,
            Im.TYPE to Im.TYPE_OTHER,
            Im.PROTOCOL to Im.PROTOCOL_CUSTOM,
            Im.CUSTOM_PROTOCOL to label.ifBlank { "Chat" },
        )
    }
}
