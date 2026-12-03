package desu.inugram.helpers.media

import androidx.media3.extractor.jpeg.MotionPhotoDescription
import androidx.media3.extractor.jpeg.XmpMotionPhotoDescriptionParser
import org.telegram.messenger.GalleryPhotoPool
import org.telegram.messenger.ImageLoader
import org.telegram.messenger.ImageReceiver
import org.telegram.messenger.MediaController
import org.telegram.messenger.Utilities
import org.telegram.ui.PhotoViewer
import org.telegram.utils.gallery.GallerySnapshot
import java.util.concurrent.ConcurrentHashMap

object GalleryHelper {
    private class Entry(val dateModified: Long, val description: MotionPhotoDescription?)

    private val cache = ConcurrentHashMap<Int, Entry>()

    // ASCII byte signatures present in motion-photo / micro-video XMP only.
    // generic XMP (lightroom edits, copyright, etc.) doesn't contain these.
    // quick byte scan to skip the expensive xml parsing for photos that are definitely not "live"
    private val MOTION_SIGNATURES = arrayOf(
        "MotionPhoto".toByteArray(Charsets.US_ASCII),
        "MicroVideo".toByteArray(Charsets.US_ASCII),
    )

    @JvmStatic
    fun lookupXmp(imageId: Int, dateModified: Long, xmpBlob: ByteArray): MotionPhotoDescription? {
        val cached = cache[imageId]
        if (cached != null && cached.dateModified == dateModified) {
            return cached.description
        }
        if (!containsSignature(xmpBlob)) {
            cache[imageId] = Entry(dateModified, null)
            return null
        }
        val description = try {
            XmpMotionPhotoDescriptionParser.parse(String(xmpBlob))
        } catch (_: Exception) {
            null
        }
        cache[imageId] = Entry(dateModified, description)
        return description
    }

    private fun containsSignature(blob: ByteArray): Boolean {
        for (sig in MOTION_SIGNATURES) {
            if (findSequence(blob, sig) >= 0) return true
        }
        return false
    }

    private fun findSequence(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || haystack.size < needle.size) return -1
        val end = haystack.size - needle.size
        outer@ for (i in 0..end) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private val invalidatedThumbIds = HashSet<Int>()

    @JvmStatic
    fun onGalleryFileChanged(entry: MediaController.PhotoEntry) {
        cache.remove(entry.imageId)
        for (scheme in arrayOf("thumb", "vthumb")) {
            ImageLoader.getInstance().removeImage(Utilities.MD5("$scheme://${entry.imageId}:${entry.path}"))
        }
        invalidatedThumbIds.add(entry.imageId)
    }

    @JvmStatic
    fun invalidateThumbnailIfChanged(
        receiver: ImageReceiver,
        previous: MediaController.PhotoEntry?,
        current: MediaController.PhotoEntry,
    ) {
        val flagged = invalidatedThumbIds.remove(current.imageId)
        if (!flagged && !hasMediaChanged(previous, current)) return
        receiver.imageKey?.let { ImageLoader.getInstance().removeImage(it) }
        receiver.clearImage()
    }

    @JvmStatic
    fun syncPhotoViewer(pool: GalleryPhotoPool, snapshot: GallerySnapshot) {
        if (isPhotoViewerEditing()) return
        val viewer = PhotoViewer.getInstance()
        val shown = viewer.imagesArrLocals.getOrNull(viewer.currentIndex) as? MediaController.PhotoEntry
        val shownItem = pool.itemOf(shown)
        pool.sync(snapshot) { true }
        if (shownItem != null && pool.itemOf(shown) !== shownItem) {
            viewer.inu_reloadCurrentPhoto()
        }
    }

    @JvmStatic
    fun isPhotoViewerEditing(): Boolean {
        return PhotoViewer.hasInstance() && PhotoViewer.getInstance().inu_isInEditMode()
    }

    @JvmStatic
    fun reconcileSendEntry(index: Int, resolved: MediaController.PhotoEntry?): MediaController.PhotoEntry? {
        if (!PhotoViewer.hasInstance()) return resolved
        val viewer = PhotoViewer.getInstance()
        if (!viewer.isVisible) return resolved
        val photos = viewer.imagesArrLocals
        if (index !in photos.indices) return resolved
        val shown = photos[index] as? MediaController.PhotoEntry ?: return resolved
        if (shown === resolved) return resolved
        android.util.Log.e("inu-gallery", "reconcileSendEntry: mismatch at index=$index shown=${shown.imageId} resolved=${resolved?.imageId}")
        if (resolved != null && resolved.imageId == shown.imageId) {
            resolved.copyFrom(shown)
            return resolved
        }
        return shown
    }

    private fun hasMediaChanged(
        previous: MediaController.PhotoEntry?,
        current: MediaController.PhotoEntry,
    ): Boolean {
        if (previous == null || previous.imageId != current.imageId) return false
        return previous.dateTaken != current.dateTaken ||
            previous.size != current.size ||
            previous.width != current.width ||
            previous.height != current.height ||
            previous.orientation != current.orientation ||
            previous.path != current.path
    }
}
