/*
 * This is the source code of Telegram for Android v. 5.x.x.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 *
 * Copyright Nikolai Kudashov, 2013-2018.
 */

package desu.inugram.ui.drawer

import android.content.Context
import android.graphics.Canvas
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.text.SpannableStringBuilder
import android.util.TypedValue
import android.view.Gravity
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
// #if PLUGINS
import desu.inugram.helpers.plugins.QuickJs
import desu.inugram.helpers.plugins.ui.PluginIcons
// #endif
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.DocumentObject
import org.telegram.messenger.FileLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.ImageLocation
import org.telegram.messenger.MediaDataController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.SvgHelper
import org.telegram.messenger.UserConfig
import org.telegram.tlgen.TLGen_AttachMenuBot_attachMenuBot
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BackupImageView
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.RLottieImageView
import org.telegram.ui.FilterCreateActivity

class DrawerActionCell(context: Context) : FrameLayout(context) {

    private val imageView: BackupImageView
    private val textView: TextView
    private var currentId: Int = 0
    private val rect = RectF()

    init {
        imageView = BackupImageView(context)
        imageView.setColorFilter(PorterDuffColorFilter(Theme.getColor(Theme.key_chats_menuItemIcon), PorterDuff.Mode.SRC_IN))
        imageView.imageReceiver.setFileLoadingPriority(FileLoader.PRIORITY_HIGH)

        textView = TextView(context)
        textView.setTextColor(Theme.getColor(Theme.key_chats_menuItemText))
        textView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
        textView.typeface = AndroidUtilities.bold()
        textView.gravity = Gravity.CENTER_VERTICAL or Gravity.LEFT
        addView(imageView, LayoutHelper.createFrame(24, 24f, Gravity.LEFT or Gravity.TOP, 16f, 12f, 0f, 0f))
        addView(textView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat(), Gravity.LEFT or Gravity.TOP, 60f, 0f, 24f, 0f))

        setWillNotDraw(false)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val error = currentId == 8 && MessagesController.getInstance(UserConfig.selectedAccount).pendingSuggestions.let {
            it.contains("VALIDATE_PHONE_NUMBER") || it.contains("VALIDATE_PASSWORD")
        }
        if (error) {
            val countTop = AndroidUtilities.dp(12.5f)
            val countWidth = AndroidUtilities.dp(9f)
            val countLeft = measuredWidth - countWidth - AndroidUtilities.dp(24f)

            val x = countLeft - AndroidUtilities.dp(5.5f)
            rect.set(x.toFloat(), countTop.toFloat(), (x + countWidth + AndroidUtilities.dp(14f)).toFloat(), (countTop + AndroidUtilities.dp(23f)).toFloat())
            // redError is always false after removing currentError; badge always uses archiveBackground
            Theme.chat_docBackPaint.color = Theme.getColor(Theme.key_chats_archiveBackground)
            canvas.drawRoundRect(rect, 11.5f * AndroidUtilities.density, 11.5f * AndroidUtilities.density, Theme.chat_docBackPaint)

            val w = Theme.dialogs_errorDrawable.intrinsicWidth
            val h = Theme.dialogs_errorDrawable.intrinsicHeight
            Theme.dialogs_errorDrawable.setBounds(
                (rect.centerX() - w / 2).toInt(), (rect.centerY() - h / 2).toInt(),
                (rect.centerX() + w / 2).toInt(), (rect.centerY() + h / 2).toInt()
            )
            Theme.dialogs_errorDrawable.draw(canvas)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(AndroidUtilities.dp(48f), MeasureSpec.EXACTLY)
        )
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        textView.setTextColor(Theme.getColor(Theme.key_chats_menuItemText))
    }

    fun setTextAndIcon(id: Int, text: CharSequence, resId: Int) {
        currentId = id
        try {
            textView.text = text
            textView.setTextColor(Theme.getColor(Theme.key_chats_menuItemText))
            imageView.setColorFilter(PorterDuffColorFilter(Theme.getColor(Theme.key_chats_menuItemIcon), PorterDuff.Mode.SRC_IN))
            imageView.setImageResource(resId)
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    // #if PLUGINS
    private var pluginIconView: RLottieImageView? = null

    fun setPluginIcon(spec: String?, engine: QuickJs?) {
        if (spec == null || engine == null) {
            pluginIconView?.let(PluginIcons::clearIcon)
            imageView.visibility = VISIBLE
            return
        }
        val view = pluginIconView ?: RLottieImageView(context).also {
            it.scaleType = ImageView.ScaleType.CENTER
            addView(it, LayoutHelper.createFrame(24, 24f, Gravity.LEFT or Gravity.TOP, 16f, 12f, 0f, 0f))
            pluginIconView = it
        }
        view.colorFilter = PorterDuffColorFilter(Theme.getColor(Theme.key_chats_menuItemIcon), PorterDuff.Mode.SRC_IN)
        imageView.visibility = if (PluginIcons.setIcon(view, spec, engine)) INVISIBLE else VISIBLE
    }
    // #endif

    fun setBot(bot: TLGen_AttachMenuBot_attachMenuBot) {
        currentId = bot.bot_id.toInt()
        try {
            textView.text = if (bot.side_menu_disclaimer_needed) applyNewSpan(bot.short_name) else bot.short_name
            val botIcon = MediaDataController.getSideAttachMenuBotIcon(bot)
            if (botIcon != null) {
                val photoSize = FileLoader.getClosestPhotoSizeWithSize(botIcon.icon.thumbs, 24 * 3)
                val svgThumb = DocumentObject.getSvgThumb(botIcon.icon.thumbs, Theme.key_emptyListPlaceholder, 0.2f)
                imageView.setImage(
                    ImageLocation.getForDocument(botIcon.icon), "24_24",
                    ImageLocation.getForDocument(photoSize, botIcon.icon), "24_24",
                    svgThumb ?: context.resources.getDrawable(R.drawable.msg_bot).mutate(),
                    bot
                )
            } else {
                imageView.setImageResource(R.drawable.msg_bot)
            }
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.Button"
        info.addAction(AccessibilityNodeInfo.ACTION_CLICK)
        info.addAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)
        info.text = textView.text
        info.className = TextView::class.java.name
    }

    companion object {
        @JvmStatic
        fun applyNewSpan(str: String): CharSequence {
            val ssb = SpannableStringBuilder(str)
            ssb.append("  d")
            val span = FilterCreateActivity.NewSpan(10f)
            span.setColor(Theme.getColor(Theme.key_premiumGradient1))
            ssb.setSpan(span, ssb.length - 1, ssb.length, 0)
            return ssb
        }
    }
}
