package tech.extrabox.vibecontacts.ui

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import tech.extrabox.vibecontacts.MainActivity
import tech.extrabox.vibecontacts.app
import tech.extrabox.vibecontacts.data.Birthday
import tech.extrabox.vibecontacts.data.Contact
import tech.extrabox.vibecontacts.data.Deed
import tech.extrabox.vibecontacts.data.Detail
import tech.extrabox.vibecontacts.data.Draft
import tech.extrabox.vibecontacts.data.Kind
import tech.extrabox.vibecontacts.nearby.Nearby
import tech.extrabox.vibecontacts.vcard.Card
import tech.extrabox.vibecontacts.vcard.writeCards

/**
 * Opens the phone, messaging or mail app for someone. What is remembered is that the button was
 * pressed. Whether anyone answered is not known here, and not asked.
 */
fun act(context: Context, contact: Contact, deed: Deed, detail: Detail? = null) {
    val target = detail ?: contact.main(if (deed == Deed.Mail) Kind.Email else Kind.Phone) ?: return
    val intent = when (deed) {
        Deed.Call -> Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", target.value, null))
        Deed.Message -> Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", target.value, null))
        Deed.Mail -> Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", target.value, null))
        else -> return
    }
    if (context.open(intent)) context.app.store.record(contact, deed)
}

/** Opens a detail in the app made for it. */
fun open(context: Context, contact: Contact, detail: Detail) {
    when (detail.kind) {
        Kind.Phone -> act(context, contact, Deed.Call, detail)
        Kind.Email -> act(context, contact, Deed.Mail, detail)
        Kind.Address -> context.open(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(detail.text.replace('\n', ' ')))))
        Kind.Website -> {
            val address = detail.value.let { if ("://" in it) it else "https://$it" }
            context.open(Intent(Intent.ACTION_VIEW, Uri.parse(address)))
        }
        else -> Unit
    }
}

val Detail.canOpen: Boolean get() = kind == Kind.Phone || kind == Kind.Email || kind == Kind.Address || kind == Kind.Website

private fun Context.open(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (_: ActivityNotFoundException) {
    Toast.makeText(this, "No app on this phone opens this.", Toast.LENGTH_LONG).show()
    false
}

/** Hands a card to an app the user picks. */
fun shareToApps(context: Context, card: Card, asText: Boolean): Boolean {
    val intent = Intent(Intent.ACTION_SEND)
    if (asText) {
        intent.setType("text/plain").putExtra(Intent.EXTRA_TEXT, card.text)
    } else {
        // One card at a time is enough, and none should stay behind.
        val folder = File(context.cacheDir, "cards").apply {
            deleteRecursively()
            mkdirs()
        }
        val file = File(folder, card.fileName).apply { writeBytes(writeCards(listOf(card))) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        intent.setType(Nearby.CARD_TYPE).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = android.content.ClipData.newRawUri(card.title, uri)
    }
    return try {
        context.startActivity(
            Intent.createChooser(intent, null).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, MainActivity::class.java))),
        )
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}

/** Passes a change on to another contacts app, for when Android does not let this one make it. */
fun handOver(context: Context, before: Contact?, draft: Draft, onCard: Boolean = false) {
    val intent = if (before != null) {
        Intent(if (onCard) Intent.ACTION_VIEW else Intent.ACTION_EDIT, ContactsContract.Contacts.getLookupUri(before.id, before.key))
    } else {
        Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI).apply {
            val insert = ContactsContract.Intents.Insert.NAME
            putExtra(insert, draft.name.full)
            val phones = draft.details.filter { it.kind == Kind.Phone }
            val mails = draft.details.filter { it.kind == Kind.Email }
            listOf(ContactsContract.Intents.Insert.PHONE, ContactsContract.Intents.Insert.SECONDARY_PHONE, ContactsContract.Intents.Insert.TERTIARY_PHONE)
                .zip(phones).forEach { (name, detail) -> putExtra(name, detail.value) }
            listOf(ContactsContract.Intents.Insert.EMAIL, ContactsContract.Intents.Insert.SECONDARY_EMAIL, ContactsContract.Intents.Insert.TERTIARY_EMAIL)
                .zip(mails).forEach { (name, detail) -> putExtra(name, detail.value) }
            draft.details.find { it.kind == Kind.Work }?.let {
                putExtra(ContactsContract.Intents.Insert.JOB_TITLE, it.part(0))
                putExtra(ContactsContract.Intents.Insert.COMPANY, it.part(1))
            }
            draft.details.find { it.kind == Kind.Address }?.let { putExtra(ContactsContract.Intents.Insert.POSTAL, it.text) }
            // What has no field of its own in this handover still travels along, in the form's data rows.
            val dates = draft.details.filter { it.kind == Kind.Birthday && Birthday.parse(it.value) != null }.map {
                android.content.ContentValues().apply {
                    put(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Event.CONTENT_ITEM_TYPE)
                    put(ContactsContract.CommonDataKinds.Event.TYPE, ContactsContract.CommonDataKinds.Event.TYPE_BIRTHDAY)
                    put(ContactsContract.CommonDataKinds.Event.START_DATE, it.value)
                }
            }
            if (dates.isNotEmpty()) putParcelableArrayListExtra(ContactsContract.Intents.Insert.DATA, ArrayList(dates))
        }
    }
    context.open(
        Intent.createChooser(intent, "Change it in")
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, MainActivity::class.java))),
    )
}
