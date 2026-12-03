package desu.inugram.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.Emoji
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.AvatarDrawable
import org.telegram.ui.Components.BackupImageView
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.LayoutHelper

fun createAccountPopup(
    fragment: BaseFragment,
    anchor: View,
    accounts: List<Int>,
    selected: Int,
    onSelect: (Int) -> Unit,
): ItemOptions {
    val o = ItemOptions.makeOptions(fragment, anchor).setLongPressSelectionEnabled(false)
    o.setDimAlpha(0)
    for (account in accounts) {
        val view = createAccountRow(fragment, account, account == selected)
        view.setOnClickListener {
            o.dismiss()
            if (account != selected) onSelect(account)
        }
        o.addView(view, LayoutHelper.createLinear(230, 48))
    }
    return o
}

private fun createAccountRow(fragment: BaseFragment, account: Int, selected: Boolean): View {
    val ctx = fragment.context
    val rp = fragment.resourceProvider
    val user = UserConfig.getInstance(account).currentUser
    val avatarDrawable = AvatarDrawable().apply { setInfo(user) }

    val avatarContainer = object : FrameLayout(ctx) {
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun dispatchDraw(canvas: Canvas) {
            if (selected) {
                ringPaint.style = Paint.Style.STROKE
                ringPaint.strokeWidth = AndroidUtilities.dp(1.33f).toFloat()
                ringPaint.color = Theme.getColor(Theme.key_featuredStickers_addButton, rp)
                canvas.drawCircle(width / 2f, height / 2f, AndroidUtilities.dp(16f).toFloat(), ringPaint)
            }
            super.dispatchDraw(canvas)
        }
    }
    val avatarView = BackupImageView(ctx).apply {
        setRoundRadius(AndroidUtilities.dp(16f))
        imageReceiver.currentAccount = account
        setForUserOrChat(user, avatarDrawable)
        if (selected) {
            scaleX = 0.833f
            scaleY = 0.833f
        }
    }
    avatarContainer.addView(avatarView, LayoutHelper.createFrame(32, 32f, Gravity.CENTER, 1f, 1f, 1f, 1f))

    val nameView = TextView(ctx).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
        setTextColor(Theme.getColor(Theme.key_dialogTextBlack, rp))
        text = Emoji.replaceEmoji(UserObject.getUserName(user), paint.fontMetricsInt, false)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }

    return LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        background = Theme.createRadSelectorDrawable(Theme.getColor(Theme.key_listSelector, rp), 0, 0)
        addView(avatarContainer, LayoutHelper.createLinear(34, 34, Gravity.CENTER_VERTICAL, 12, 0, 0, 0))
        addView(
            nameView,
            LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL, 13, 0, 14, 0)
        )
    }
}
