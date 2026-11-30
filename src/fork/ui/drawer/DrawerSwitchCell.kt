package desu.inugram.ui.drawer

import android.content.Context
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.TextView
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BackupImageView
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.Switch
import kotlin.math.abs

class DrawerSwitchCell(context: Context) : FrameLayout(context) {

    private val imageView: BackupImageView
    private val textView: TextView
    private val checkBox: Switch

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val isRTL get() = LocaleController.isRTL

    var onSwitchToggled: ((switchView: View, checked: Boolean) -> Unit)? = null

    init {
        imageView = BackupImageView(context)
        imageView.setColorFilter(PorterDuffColorFilter(Theme.getColor(Theme.key_chats_menuItemIcon), PorterDuff.Mode.SRC_IN))

        textView = TextView(context)
        textView.setTextColor(Theme.getColor(Theme.key_chats_menuItemText))
        textView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
        textView.typeface = AndroidUtilities.bold()
        textView.gravity = Gravity.CENTER_VERTICAL or (if (isRTL) Gravity.RIGHT else Gravity.LEFT)

        checkBox = Switch(context)
        checkBox.setColors(Theme.key_switchTrack, Theme.key_switchTrackChecked, Theme.key_chats_menuBackground, Theme.key_chats_menuBackground)
        checkBox.isClickable = false
        checkBox.isFocusable = false

        val startGravity = if (isRTL) Gravity.RIGHT else Gravity.LEFT
        val endGravity = if (isRTL) Gravity.LEFT else Gravity.RIGHT
        addView(imageView, LayoutHelper.createFrame(24, 24f, startGravity or Gravity.TOP, if (isRTL) 0f else 16f, 12f, if (isRTL) 16f else 0f, 0f))
        addView(textView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat(), startGravity or Gravity.TOP, if (isRTL) 70f else 60f, 0f, if (isRTL) 60f else 70f, 0f))
        addView(checkBox, LayoutHelper.createFrame(37, 24f, endGravity or Gravity.CENTER_VERTICAL, if (isRTL) 20f else 0f, 0f, if (isRTL) 0f else 20f, 0f))

        // Switch draws a larger thumb/ripple than its measured bounds — allow it to overdraw.
        setClipChildren(false)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        textView.setTextColor(Theme.getColor(Theme.key_chats_menuItemText))
        imageView.setColorFilter(PorterDuffColorFilter(Theme.getColor(Theme.key_chats_menuItemIcon), PorterDuff.Mode.SRC_IN))
        checkBox.setColors(Theme.key_switchTrack, Theme.key_switchTrackChecked, Theme.key_chats_menuBackground, Theme.key_chats_menuBackground)
    }

    private var switchDownX = -1f
    private var inSwitchZone = false

    private fun isInSwitchZone(x: Float): Boolean {
        if (checkBox.visibility != VISIBLE) return false
        // hit zone: from the switch edge (with extra padding) to the near edge of the cell
        return if (isRTL) x <= checkBox.right + AndroidUtilities.dp(12f)
        else x >= checkBox.left - AndroidUtilities.dp(12f)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.action == MotionEvent.ACTION_DOWN) {
            inSwitchZone = isInSwitchZone(ev.x)
            if (inSwitchZone) {
                parent?.requestDisallowInterceptTouchEvent(true)
            }
        }
        return inSwitchZone
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!inSwitchZone) return super.onTouchEvent(event)
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                switchDownX = event.x
            }
            MotionEvent.ACTION_UP -> {
                if (abs(event.x - switchDownX) < touchSlop) toggle()
                inSwitchZone = false
            }
            MotionEvent.ACTION_CANCEL -> {
                inSwitchZone = false
            }
            // ACTION_MOVE: consumed silently to prevent the row click from firing mid-drag
        }
        return true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(AndroidUtilities.dp(48f), MeasureSpec.EXACTLY)
        )
    }

    fun bind(text: CharSequence, iconRes: Int) {
        textView.text = text
        imageView.setImageResource(iconRes)
    }

    fun toggle() {
        val newState = !checkBox.isChecked
        checkBox.setChecked(newState, true)
        onSwitchToggled?.invoke(checkBox, newState)
    }

    fun setChecked(checked: Boolean) {
        checkBox.setChecked(checked, isAttachedToWindow)
    }

    fun setSwitchVisible(visible: Boolean) {
        checkBox.visibility = if (visible) VISIBLE else GONE
    }
}
