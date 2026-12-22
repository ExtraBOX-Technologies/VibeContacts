# VibeContacts

A simple contacts app that helps you remember people. It runs on GrapheneOS and other Android phones
from Android 10, without Google Play services, and it speaks [LocalSend](https://localsend.org), so a
contact card moves to a nearby device with no account and no cloud.

## The dashboard

- **Birthdays** of the next two weeks come first. On the day itself there are buttons to call, to send a
  message and to tick it off.
- **Search** looks through names, places, jobs, numbers and your own notes. Type `leeds` or `sailing` and
  find the person, with the words that matched.
- **Activity** shows who you were last busy with. It only knows what you do in this app: it does not read
  your call history or your messages.
- **Write a note** in one tap. The date is filled in. Write first, then pick who it is about; the app
  suggests people you name in it.

## The contact card

- **How you know them**, in one short line under the name. The list shows it too.
- **Notes** come before everything else: where you met, what you last talked about.
- **Details** are shown only when they are filled in. Add phone numbers, addresses, dates, websites and
  more when you need them, with labels of your own.
- **The star** makes someone a favourite. Favourites are at the top of the contacts list, and the phone app
  shows the same ones.
- Everything saves by itself. Instead of asking whether you are sure, the app offers **Undo**.

## Duplicates

The app notices people who are in your contacts twice: the same name, the same number or the same mail
address. **Join** shows them as one person, with the details and notes of both. This is Android's own way
of joining, so nothing is deleted and other apps see one person too. Say **Not the same** and the app
won't ask again. **Join with…** in the menu of a card joins any two people, and **Separate** takes a joined
card apart again.

## Photos

People without a photo have no empty circle. There are three ways to add one, all on the phone itself:

- **Add photo** on a card. The app looks for the face in the picture, and you move and zoom it.
- **Share a picture** from the gallery, or a screenshot, to **Contact photo**, and pick who it is.
- **Photos from a file** in the settings takes the missing photos from a contacts file (`.vcf`) of another
  phone or address book. It matches people by name, number and mail address, asks when it is not sure, and
  uses nothing else in the file. Photos you already have stay as they are.

## Birthday reminders and widget

A reminder comes a few days before a birthday and on the day, with Call, Message and Done. How many days
before, and at what time, is up to you. The widget shows the birthdays of the next two weeks on the home
screen.

## Sharing a card

- Tap **Send**, tick the details to pass on, and pick a device. The other device needs LocalSend or
  VibeContacts, on the same network. Home address and birthday start unticked.
- Choose **This is me** in the menu of your own card, and the Nearby tab hands it to someone in two taps.
- Cards from others wait until you have looked at them. Add one to someone you already have, and only what
  is new is added.
- **Receive while closed** (off by default) keeps the phone ready with a quiet notification.
- **Other apps** shares the card through Android's own menu, and **Save all as a file** in the settings
  writes every contact to one file. All of it is in the open vCard format.

Transfers are encrypted and stay on the local network. VibeContacts only takes contact cards and short
messages; anything else is declined. LocalSend normally uses port 53317, which only one app on a phone can
have. VibeContacts takes it only while it is on screen and uses the next one in the background, so it
works beside LocalSend and VibePhotos.

## What stays private

Your notes, how you know someone and the activity are kept in the app's own storage, where other apps
cannot read them. They never go along when a card is sent, shared or saved as a file.

Everything else is in Android's own contacts, so other apps and your account's sync see the same people. A
note that was already there can be read by other apps. You can change it where it is; the card says who can
read it and offers to make it private.

Android's backup includes your notes only when the backup is encrypted on the phone, as with Seedvault.

## Contact Scopes

GrapheneOS can show an app only some of your contacts. VibeContacts then works with those. GrapheneOS does
not let an app change contacts this way, so the app hands changes over to the phone's own contacts app.
Notes work as usual, and notes about someone who is hidden are kept until they are back.

## Permissions

| Permission | Why |
| --- | --- |
| Contacts | To show and change them. Contact Scopes works too. |
| Nearby devices / local network | To find and reach other devices (Android 17 and newer) |
| Network (GrapheneOS) | Needed for sharing nearby. Everything else works without it. |
| Notifications | For birthday reminders, and to ask about incoming cards while the app is closed |

Calling and messaging need no permission: the app opens the phone or messaging app with the number filled
in.

## Build

Needs JDK 21 and the Android SDK.

```bash
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

To judge speed on a real phone, use the `preview` build. It is optimised like a release, but signed with
the debug key, and installs next to a release build as `tech.extrabox.vibecontacts.dev`.

```bash
./gradlew :app:assemblePreview
adb install -r app/build/outputs/apk/preview/app-preview.apk
```

The LocalSend protocol lives in `app/src/main/java/tech/extrabox/vibecontacts/localsend` and comes from
VibePhotos. Reading and writing contact cards is in `vcard` beside it. The icon and its colours are
described in [branding](branding/README.md).

VibeContacts is not affiliated with LocalSend.
