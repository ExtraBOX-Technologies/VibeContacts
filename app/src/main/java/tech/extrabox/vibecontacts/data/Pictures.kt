package tech.extrabox.vibecontacts.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.PointF
import android.media.FaceDetector
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tech.extrabox.vibecontacts.vcard.ReceivedCard

/** The square of a picture that becomes someone's photo, in the pixels of a picture of [width] by [height]. */
data class Cut(val left: Float, val top: Float, val side: Float, val width: Int, val height: Int) {
    private val largest get() = minOf(width, height).toFloat()

    /** Never so far in that only a few pixels are left. */
    private val smallest get() = minOf(SMALLEST, largest)

    /** How far in it is, from 0 to 1. Each step looks equally large, wherever it starts. */
    val zoom: Float
        get() = if (largest <= smallest) 0f else (kotlin.math.ln(largest / side) / kotlin.math.ln(largest / smallest)).coerceIn(0f, 1f)

    fun moved(x: Float, y: Float) = copy(left = left + x, top = top + y).inside()

    /** Closer or further, with the middle staying where it is. */
    fun scaled(by: Float): Cut {
        val now = (side / by).coerceIn(smallest, largest)
        return copy(left = left + (side - now) / 2, top = top + (side - now) / 2, side = now).inside()
    }

    fun zoomed(to: Float): Cut = scaled(side / (largest / Math.pow((largest / smallest).toDouble(), to.toDouble()).toFloat()))

    private fun inside() = copy(left = left.coerceIn(0f, width - side), top = top.coerceIn(0f, height - side))

    companion object {
        private const val SMALLEST = 96f

        fun middle(width: Int, height: Int): Cut {
            val side = minOf(width, height).toFloat()
            return Cut((width - side) / 2, (height - side) / 2, side, width, height)
        }

        fun around(x: Float, y: Float, side: Float, width: Int, height: Int): Cut {
            val whole = minOf(width, height).toFloat()
            val now = side.coerceIn(minOf(SMALLEST, whole), whole)
            return Cut(x - now / 2, y - now / 2, now, width, height).inside()
        }
    }
}

/** A picture to cut a photo from, not larger than it is useful to have in memory. Null if it can't be read. */
suspend fun picture(context: Context, uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
    read(ImageDecoder.createSource(context.contentResolver, uri)) { width, height -> LARGEST_PICTURE.toFloat() / maxOf(width, height) }
}

private fun read(source: ImageDecoder.Source, scale: (Int, Int) -> Float): Bitmap? = try {
    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val by = scale(info.size.width, info.size.height).coerceAtMost(1f)
        decoder.setTargetSize((info.size.width * by).toInt().coerceAtLeast(1), (info.size.height * by).toInt().coerceAtLeast(1))
    }
} catch (_: IOException) {
    null
} catch (_: SecurityException) {
    null
}

/** Where to begin: around the largest face, or else in the middle. Android finds faces itself, on the phone. */
suspend fun Bitmap.firstCut(): Cut = withContext(Dispatchers.Default) {
    val by = (FACE_SEARCH.toFloat() / maxOf(width, height)).coerceAtMost(1f)
    // It only takes this kind of bitmap, and only an even width.
    val small = Bitmap.createScaledBitmap(this@firstCut, ((width * by).toInt() / 2 * 2).coerceAtLeast(2), (height * by).toInt().coerceAtLeast(1), true)
        .copy(Bitmap.Config.RGB_565, false)
    val faces = arrayOfNulls<FaceDetector.Face>(MOST_FACES)
    FaceDetector(small.width, small.height, MOST_FACES).findFaces(small, faces)
    val face = faces.filterNotNull().filter { it.confidence() >= FaceDetector.Face.CONFIDENCE_THRESHOLD }.maxByOrNull { it.eyesDistance() }
    if (face == null) {
        Cut.middle(width, height)
    } else {
        val eyes = PointF().also(face::getMidPoint)
        // The eyes are above the middle of a head, and as far apart as a fifth of the photo, with some room around the head.
        val real = width.toFloat() / small.width
        Cut.around(eyes.x * real, (eyes.y + face.eyesDistance() * 0.4f) * real, face.eyesDistance() * 4.9f * real, width, height)
    }
}

/** The photo as Android keeps it. */
suspend fun Bitmap.photo(cut: Cut): ByteArray = withContext(Dispatchers.Default) {
    val side = cut.side.toInt().coerceIn(1, minOf(width, height))
    val square = Bitmap.createBitmap(this@photo, cut.left.toInt().coerceIn(0, width - side), cut.top.toInt().coerceIn(0, height - side), side, side)
    val small = if (side > PHOTO_SIZE) Bitmap.createScaledBitmap(square, PHOTO_SIZE, PHOTO_SIZE, true) else square
    ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }.toByteArray()
}

/**
 * A photo from a contact card, cut and made as small as Android keeps it.
 *
 * @param clip the part the sender chose: left, bottom, width and height, counted from the bottom left
 */
fun smallPhoto(jpeg: ByteArray, clip: List<Int>? = null): ByteArray? {
    // The clip is in the pixels of the picture as it was sent.
    val picture = read(ImageDecoder.createSource(ByteBuffer.wrap(jpeg))) { width, height ->
        PHOTO_SIZE.toFloat() / (clip?.let { minOf(it[2], it[3]) }?.takeIf { it > 0 } ?: minOf(width, height))
    } ?: return null
    val cut = clip?.let { clipped(it, picture, jpeg) } ?: Cut.middle(picture.width, picture.height)
    val side = cut.side.toInt().coerceIn(1, minOf(picture.width, picture.height))
    val square = Bitmap.createBitmap(
        picture,
        cut.left.toInt().coerceIn(0, picture.width - side),
        cut.top.toInt().coerceIn(0, picture.height - side),
        side,
        side,
    )
    return ByteArrayOutputStream().also { square.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }.toByteArray()
}

/** The same card with its photo cut and small. */
fun ReceivedCard.withSmallPhoto() = ReceivedCard(name, fallbackName, details, notes, photo?.let { smallPhoto(it, clip) }, wholeName)

private fun clipped(clip: List<Int>, picture: Bitmap, jpeg: ByteArray): Cut? {
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
    if (bounds.outWidth <= 0) return null
    val scale = picture.width.toFloat() / bounds.outWidth
    // A picture that was turned while it was read no longer fits the numbers.
    if (kotlin.math.abs(picture.height - bounds.outHeight * scale) > 2) return null
    return clip(clip, bounds.outWidth, bounds.outHeight, scale, picture.width, picture.height)
}

/** The square a sender chose, in a picture that was made smaller by [scale]. Null if it makes no sense. */
fun clip(clip: List<Int>, fullWidth: Int, fullHeight: Int, scale: Float, width: Int, height: Int): Cut? {
    val (left, bottom, wide, high) = clip
    if (wide <= 0 || high <= 0 || left >= fullWidth || bottom >= fullHeight || left + wide <= 0 || bottom + high <= 0) return null
    val top = fullHeight - bottom - high
    return Cut.around((left + wide / 2f) * scale, (top + high / 2f) * scale, minOf(wide, high) * scale, width, height)
}

private const val LARGEST_PICTURE = 3072
private const val FACE_SEARCH = 720
private const val MOST_FACES = 8
private const val PHOTO_SIZE = 720
private const val QUALITY = 92
