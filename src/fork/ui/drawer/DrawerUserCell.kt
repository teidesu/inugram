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
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.ContactsController
import org.telegram.messenger.DialogObject
import org.telegram.messenger.Emoji
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.NotificationsController
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.tgnet.ConnectionsManager
import org.telegram.ui.ActionBar.SimpleTextView
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.AnimatedEmojiDrawable
import org.telegram.ui.Components.AvatarDrawable
import org.telegram.ui.Components.BackupImageView
import org.telegram.ui.Components.GroupCreateCheckBox
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.Premium.PremiumGradient

class DrawerUserCell(context: Context) : FrameLayout(context), NotificationCenter.NotificationCenterDelegate {

    private val textView: SimpleTextView
    private val imageView: BackupImageView
    private val avatarDrawable: AvatarDrawable
    private val checkBox: GroupCreateCheckBox
    private val botVerification: AnimatedEmojiDrawable.SwapAnimatedEmojiDrawable
    private val status: AnimatedEmojiDrawable.SwapAnimatedEmojiDrawable

    var accountNumber: Int = -1
        private set
    private val rect = RectF()

    val rowBackground = DrawerAccountRowBackground()

    init {
        background = rowBackground
        avatarDrawable = AvatarDrawable()
        avatarDrawable.setTextSize(dp(20f))

        imageView = BackupImageView(context)
        imageView.setRoundRadius(dp(16f))
        addView(imageView, LayoutHelper.createFrame(32, 32f, Gravity.LEFT or Gravity.TOP, 12f, 8f, 0f, 0f))

        textView = SimpleTextView(context)
        textView.setPadding(0, dp(4f), 0, dp(4f))
        textView.setTextColor(Theme.getColor(Theme.key_chats_menuItemText))
        textView.setTextSize(14)
        textView.setTypeface(AndroidUtilities.bold())
        textView.setMaxLines(1)
        textView.setGravity(Gravity.LEFT or Gravity.CENTER_VERTICAL)
        textView.setEllipsizeByGradient(24)
        addView(textView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat(), Gravity.LEFT or Gravity.CENTER_VERTICAL, 60f, 0f, 16f, 0f))

        botVerification = AnimatedEmojiDrawable.SwapAnimatedEmojiDrawable(textView, dp(18f))
        status = AnimatedEmojiDrawable.SwapAnimatedEmojiDrawable(textView, dp(20f))
        textView.setRightDrawable(status)

        checkBox = GroupCreateCheckBox(context)
        checkBox.setChecked(true, false)
        checkBox.setCheckScale(0.9f)
        checkBox.setInnerRadDiff(dp(1.5f))
        checkBox.setColorKeysOverrides(Theme.key_chats_unreadCounterText, Theme.key_chats_unreadCounter, Theme.key_chats_menuBackground)
        addView(checkBox, LayoutHelper.createFrame(18, 18f, Gravity.LEFT or Gravity.TOP, 32f, 26f, 0f, 0f))

        setWillNotDraw(false)
    }

    // the list presses rows without forwarding the touch point, so the ripple would start from the center
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        rowBackground.setHotspot(ev.x, ev.y)
        return super.dispatchTouchEvent(ev)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(dp(48f), MeasureSpec.EXACTLY)
        )
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        textView.setTextColor(Theme.getColor(Theme.key_chats_menuItemText))
        status.attach()
        botVerification.attach()
        for (i in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            NotificationCenter.getInstance(i).addObserver(this, NotificationCenter.currentUserPremiumStatusChanged)
            NotificationCenter.getInstance(i).addObserver(this, NotificationCenter.updateInterfaces)
        }
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.emojiLoaded)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        status.detach()
        botVerification.detach()
        for (i in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            NotificationCenter.getInstance(i).removeObserver(this, NotificationCenter.currentUserPremiumStatusChanged)
            NotificationCenter.getInstance(i).removeObserver(this, NotificationCenter.updateInterfaces)
        }
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.emojiLoaded)

        val rightDrawable = textView.rightDrawable
        if (rightDrawable is AnimatedEmojiDrawable.WrapSizeDrawable) {
            val inner = rightDrawable.drawable
            if (inner is AnimatedEmojiDrawable) {
                inner.removeView(textView)
            }
        }
    }

    override fun didReceivedNotification(id: Int, account: Int, vararg args: Any) {
        when (id) {
            NotificationCenter.currentUserPremiumStatusChanged -> {
                if (account == accountNumber) setAccount(accountNumber)
            }
            NotificationCenter.emojiLoaded -> textView.invalidate()
            NotificationCenter.updateInterfaces -> {
                if ((args[0] as Int) and MessagesController.UPDATE_MASK_EMOJI_STATUS > 0) {
                    setAccount(accountNumber)
                }
            }
        }
    }

    fun setAccount(account: Int) {
        val animated = account == accountNumber
        accountNumber = account
        rowBackground.updateColors(account == UserConfig.selectedAccount)
        val user = UserConfig.getInstance(accountNumber).currentUser ?: return
        avatarDrawable.setInfo(account, user)
        var text: CharSequence = ContactsController.formatName(user.first_name, user.last_name)
        try {
            text = Emoji.replaceEmoji(text, textView.paint.fontMetricsInt, false)
        } catch (_: Exception) {}
        textView.setText(text)
        val emojiStatusId = UserObject.getEmojiStatusDocumentId(user)
        if (emojiStatusId != null) {
            textView.setDrawablePadding(dp(4f))
            status.set(emojiStatusId, animated)
            status.setParticles(DialogObject.isEmojiStatusCollectible(user.emoji_status), animated)
            textView.setRightDrawableOutside(true)
        } else if (MessagesController.getInstance(account).isPremiumUser(user)) {
            textView.setDrawablePadding(dp(6f))
            status.set(PremiumGradient.getInstance().premiumStarDrawableMini, animated)
            status.setParticles(false, animated)
            textView.setRightDrawableOutside(true)
        } else {
            status.set(null as Drawable?, animated)
            status.setParticles(false, animated)
            textView.setRightDrawableOutside(false)
        }
        val botVerificationId = DialogObject.getBotVerificationIcon(user)
        if (botVerificationId == 0L || ConnectionsManager.getInstance(account).isTestBackend() != ConnectionsManager.getInstance(UserConfig.selectedAccount).isTestBackend()) {
            botVerification.set(null as Drawable?, false)
            textView.setLeftDrawable(null)
        } else {
            botVerification.set(botVerificationId, false)
            botVerification.setColor(Theme.getColor(Theme.key_featuredStickers_addButton))
            textView.setLeftDrawable(botVerification)
        }
        status.setColor(Theme.getColor(Theme.key_chats_verifiedBackground))
        imageView.imageReceiver.setCurrentAccount(account)
        imageView.setForUserOrChat(user, avatarDrawable)
        checkBox.visibility = if (account == UserConfig.selectedAccount) VISIBLE else INVISIBLE
    }

    override fun onDraw(canvas: Canvas) {
        if (UserConfig.getActivatedAccountsCount() <= 1 || !NotificationsController.getInstance(accountNumber).showBadgeNumber) {
            textView.setRightPadding(0)
            return
        }
        val counter = MessagesStorage.getInstance(accountNumber).mainUnreadCount
        if (counter <= 0) {
            textView.setRightPadding(0)
            return
        }

        val text = String.format("%d", counter)
        val countTop = dp(12.5f)
        val textWidth = Math.ceil(Theme.dialogs_countTextPaint.measureText(text).toDouble()).toInt()
        val countWidth = maxOf(dp(10f), textWidth)
        val countLeft = measuredWidth - countWidth - dp(24f)

        val x = countLeft - dp(5.5f)
        rect.set(x.toFloat(), countTop.toFloat(), (x + countWidth + dp(14f)).toFloat(), (countTop + dp(23f)).toFloat())
        canvas.drawRoundRect(rect, 11.5f * AndroidUtilities.density, 11.5f * AndroidUtilities.density, Theme.dialogs_countPaint)

        canvas.drawText(text, rect.left + (rect.width() - textWidth) / 2, countTop + dp(16f).toFloat(), Theme.dialogs_countTextPaint)

        textView.setRightPadding(countWidth + dp(26f))
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.addAction(AccessibilityNodeInfo.ACTION_CLICK)
    }
}
