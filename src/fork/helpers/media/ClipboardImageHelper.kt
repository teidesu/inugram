package desu.inugram.helpers.media

import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.view.View
import android.widget.FrameLayout
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Stories.recorder.StoryEntry
import java.io.File
import java.io.IOException

object ClipboardImageHelper {
    @JvmStatic
    fun hasImage(context: Context): Boolean {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        return clipboard.primaryClipDescription?.hasMimeType("image/*") == true
    }

    @JvmStatic
    fun pasteImage(
        editor: View,
        bulletinContainer: FrameLayout,
        account: Int,
        resourcesProvider: Theme.ResourcesProvider?,
        onPasted: Utilities.Callback<String>,
    ) {
        val context = editor.context
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = clipboard.primaryClip
        val uri = clip?.takeIf { it.description.hasMimeType("image/*") }
            ?.let { (0 until it.itemCount).firstNotNullOfOrNull { i -> it.getItemAt(i).uri } }

        Utilities.globalQueue.postRunnable {
            var file: File? = null
            val isPasted = try {
                val input = uri?.let { context.contentResolver.openInputStream(it) }
                    ?: throw IOException("no image in clipboard")
                file = StoryEntry.makeCacheFile(account, false)
                input.use { source -> file.outputStream().use { source.copyTo(it) } }
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, options)
                if (options.outWidth <= 0 || options.outHeight <= 0) throw IOException("clipboard image is not decodable")
                true
            } catch (e: Exception) {
                FileLog.e(e)
                false
            }
            if (!isPasted) file?.delete()

            AndroidUtilities.runOnUIThread {
                if (!editor.isAttachedToWindow) {
                    file?.delete()
                } else if (isPasted && file != null) {
                    onPasted.run(file.absolutePath)
                } else {
                    BulletinFactory.of(bulletinContainer, resourcesProvider)
                        .createErrorBulletin(LocaleController.getString(R.string.ErrorOccurred), resourcesProvider)
                        .show()
                }
            }
        }
    }
}
