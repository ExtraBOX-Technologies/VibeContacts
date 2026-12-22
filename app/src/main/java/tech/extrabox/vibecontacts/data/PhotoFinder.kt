package tech.extrabox.vibecontacts.data

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import tech.extrabox.vibecontacts.vcard.ReceivedCard
import tech.extrabox.vibecontacts.vcard.readCards

/** A photo for someone who has none. */
class FoundPhoto(val person: Person, val file: File, /** The name on the card. */ val named: String, val sure: Boolean)

sealed interface PhotoSearch {
    /** [cards] read so far. */
    data class Reading(val cards: Int) : PhotoSearch

    /**
     * @param photos how many cards had a photo at all
     * @param strangers how many of those are about nobody in the contacts
     */
    class Found(val photos: Int, val strangers: Int, val found: List<FoundPhoto>) : PhotoSearch

    data class Adding(val done: Int, val of: Int) : PhotoSearch

    data object Unreadable : PhotoSearch
}

/** Looks through a contacts file for photos of people who have none here. Nothing else in the file is used. */
class PhotoFinder(context: Context, private val phonebook: Phonebook, private val people: People, private val scope: CoroutineScope) {
    private val folders = File(context.cacheDir, "photos")
    private val mutableState = MutableStateFlow<PhotoSearch?>(null)
    val state: StateFlow<PhotoSearch?> = mutableState.asStateFlow()
    private var work: Job? = null

    fun read(open: () -> InputStream?) = search { found ->
        val stream = open() ?: throw IOException()
        stream.buffered().use { found(readCards(it)) }
    }

    fun look(cards: List<ReceivedCard>) = search { found -> found(cards.asSequence()) }

    private fun search(give: ((Sequence<ReceivedCard>) -> Unit) -> Unit) {
        stop()
        mutableState.value = PhotoSearch.Reading(0)
        work = scope.launch(Dispatchers.IO) {
            val everyone = people.ready() ?: return@launch stopNow()
            val likeness = Likeness(everyone.people)
            val found = LinkedHashMap<Long, FoundPhoto>()
            var cards = 0
            var photos = 0
            var strangers = 0
            // Its own folder, so a search that was stopped can't write into this one.
            val folder = File(folders, "${System.nanoTime()}").apply { mkdirs() }
            try {
                give { all ->
                    for (card in all) {
                        ensureActive()
                        if (++cards % 10 == 0) mutableState.value = PhotoSearch.Reading(cards)
                        val picture = card.photo ?: continue
                        photos++
                        val likely = likeness.find(card)
                        if (likely == null) {
                            strangers++
                            continue
                        }
                        val without = likely.people.filter { it.contact.photo == null && (likely.sure || it.id !in found) && found[it.id]?.sure != true }
                        if (without.isEmpty()) continue
                        val small = smallPhoto(picture, card.clip) ?: continue
                        val file = File(folder, "$cards.jpg").apply { writeBytes(small) }
                        without.forEach { found[it.id] = FoundPhoto(it, file, card.title, likely.sure) }
                    }
                }
            } catch (_: IOException) {
                cards = 0
            } catch (_: SecurityException) {
                cards = 0
            }
            ensureActive()
            mutableState.value = if (cards == 0) {
                PhotoSearch.Unreadable
            } else {
                PhotoSearch.Found(photos, strangers, found.values.sortedWith(compareBy({ !it.sure }, { everyone.people.indexOf(it.person) })))
            }
        }
    }

    /** Returns the parts of contacts that got a photo. */
    suspend fun add(photos: List<FoundPhoto>): List<Long> {
        mutableState.value = PhotoSearch.Adding(0, photos.size)
        val added = phonebook.addPhotos(
            photos.map { photo ->
                photo.person.contact to {
                    try {
                        photo.file.readBytes()
                    } catch (_: IOException) {
                        null
                    }
                }
            },
        ) { mutableState.value = PhotoSearch.Adding(it, photos.size) }
        stopNow()
        return added
    }

    fun stop() {
        // Photos being added are not left half done.
        if (mutableState.value is PhotoSearch.Adding) return
        work?.cancel()
        stopNow()
    }

    private fun stopNow() {
        mutableState.value = null
        folders.deleteRecursively()
    }
}
