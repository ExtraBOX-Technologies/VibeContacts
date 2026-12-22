package tech.extrabox.vibecontacts

import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.ContactsContract.Intents.Insert
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.extrabox.vibecontacts.data.Deed
import tech.extrabox.vibecontacts.data.Detail
import tech.extrabox.vibecontacts.data.Draft
import tech.extrabox.vibecontacts.data.Kind
import tech.extrabox.vibecontacts.data.Name
import tech.extrabox.vibecontacts.data.withSmallPhoto
import tech.extrabox.vibecontacts.ui.AppRoot
import tech.extrabox.vibecontacts.ui.AppViewModel
import tech.extrabox.vibecontacts.ui.Cropping
import tech.extrabox.vibecontacts.ui.Tab
import tech.extrabox.vibecontacts.ui.VibeTheme
import tech.extrabox.vibecontacts.ui.act
import tech.extrabox.vibecontacts.vcard.readCards

class MainActivity : ComponentActivity() {
    private val model: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Coming back from the recents list is not another request to open the same file.
        val old = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !old) handle(intent)
        setContent { VibeTheme { AppRoot(model) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onStart() {
        super.onStart()
        // Access, or the choice in Contact Scopes, may have been changed while we were away.
        app.phonebook.refresh()
        app.nearby.recheck()
    }

    private fun handle(intent: Intent) {
        val type = intent.type ?: intent.data?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT }?.let(contentResolver::getType)
        when (intent.action) {
            ACTION_NEARBY -> {
                model.show(Tab.Nearby)
                model.lookAtWaiting()
            }
            ACTION_CARD -> model.openCard(intent.getLongExtra(EXTRA_CONTACT, 0))
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> {
                val uri = intent.data ?: return
                if (type in CARD_TYPES) read(uri) else find(uri, edit = intent.action == Intent.ACTION_EDIT)
            }
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { uri ->
                if (type?.startsWith("image/") != true) return read(uri)
                if (isOutside(uri)) model.cropping = Cropping(uri) { model.photoFor = it }
            }
            Intent.ACTION_INSERT -> model.edit(null, given(intent))
            Intent.ACTION_INSERT_OR_EDIT -> model.addTo = given(intent)
        }
    }

    /** Another app names a contact by an address that may be older than the contact's current id. */
    private fun find(uri: Uri, edit: Boolean) {
        lifecycleScope.launch {
            val id = withContext(Dispatchers.IO) {
                try {
                    val contact = if (uri.pathSegments.firstOrNull() == "raw_contacts") {
                        ContactsContract.RawContacts.getContactLookupUri(contentResolver, uri)
                    } else {
                        uri
                    }
                    contact?.let { ContactsContract.Contacts.lookupContact(contentResolver, it) }?.lastPathSegment?.toLongOrNull()
                } catch (_: RuntimeException) {
                    // Not an address of a contact, or not one we may see.
                    null
                }
            }
            when {
                id == null -> Toast.makeText(this@MainActivity, "This contact is not among the ones VibeContacts can see.", Toast.LENGTH_LONG).show()
                edit -> {
                    model.openCard(id)
                    app.people.ready()?.byId?.get(id)?.let { model.edit(it.contact) }
                }
                else -> model.openCard(id)
            }
        }
    }

    /** Refuses paths into our own private files, which another app could hand us. */
    private fun isOutside(uri: Uri) = uri.scheme == ContentResolver.SCHEME_CONTENT && uri.authority?.startsWith(packageName) != true

    private fun read(uri: Uri) {
        if (!isOutside(uri)) return
        lifecycleScope.launch {
            var expired = false
            val content = withContext(Dispatchers.IO) {
                try {
                    // A whole address book with photos is only small enough with the photos made small.
                    contentResolver.openInputStream(uri)?.buffered()?.use { input ->
                        readCards(input).map { if ((it.photo?.size ?: 0) > LARGE_PHOTO) it.withSmallPhoto() else it }.toList()
                    }
                } catch (_: IOException) {
                    null
                } catch (_: SecurityException) {
                    // Android may start us again with an old request, whose permission is long gone.
                    expired = true
                    null
                }
            }
            if (expired) return@launch
            if (content == null || !model.lookAt(content)) {
                Toast.makeText(this@MainActivity, "There is no contact card in this file.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun given(intent: Intent): Draft {
        fun extra(name: String) = intent.getStringExtra(name).orEmpty()
        val name = extra(Insert.NAME).trim()
        return Draft(
            Name(first = name.substringBeforeLast(' '), last = name.substringAfterLast(' ', "")),
            buildList {
                listOf(Insert.PHONE, Insert.SECONDARY_PHONE, Insert.TERTIARY_PHONE).forEach { add(Detail(Kind.Phone, extra(it))) }
                listOf(Insert.EMAIL, Insert.SECONDARY_EMAIL, Insert.TERTIARY_EMAIL).forEach { add(Detail(Kind.Email, extra(it))) }
                add(Detail(Kind.Work, parts = listOf(extra(Insert.JOB_TITLE), extra(Insert.COMPANY), "")))
                add(Detail(Kind.Address, parts = listOf(extra(Insert.POSTAL))))
            }.filterNot { it.isBlank },
        )
    }

    companion object {
        const val ACTION_NEARBY = "tech.extrabox.vibecontacts.NEARBY"
        private const val ACTION_CARD = "tech.extrabox.vibecontacts.CARD"
        private const val EXTRA_CONTACT = "contact"
        private const val LARGE_PHOTO = 200_000
        private val CARD_TYPES = setOf("text/x-vcard", "text/vcard", "text/directory")

        fun card(context: Context, contact: Long): Intent =
            Intent(context, MainActivity::class.java).setAction(ACTION_CARD).putExtra(EXTRA_CONTACT, contact)
    }
}

/** Starts the call, message or mail from a birthday notification, and remembers that it was pressed. */
class ActActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getLongExtra(CONTACT, 0)
        val deed = Deed.entries.find { it.name == intent.action }
        app.reminders.dismiss(id)
        lifecycleScope.launch {
            val person = app.people.ready()?.byId?.get(id)
            if (person != null && deed != null) act(this@ActActivity, person.contact, deed)
            finish()
        }
    }

    companion object {
        private const val CONTACT = "contact"

        fun pending(context: Context, contact: Long, deed: Deed): PendingIntent = PendingIntent.getActivity(
            context,
            contact.toInt(),
            Intent(context, ActActivity::class.java).setAction(deed.name).putExtra(CONTACT, contact).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
