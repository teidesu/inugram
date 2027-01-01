package desu.inugram.helpers.news

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.text.TextUtils
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.FeedItemCell
import org.telegram.ui.Components.AvatarsDrawable
import org.telegram.ui.Components.AvatarsImageView
import org.telegram.ui.Components.CubicBezierInterpolator
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.LoadingDrawable
import org.telegram.ui.Components.Reactions.ReactionsLayoutInBubble

class FeedPostFooter(private val cell: FeedItemCell, private val resourcesProvider: Theme.ResourcesProvider?) {
    val reactions = ReactionsLayoutInBubble(cell, null)
    private val accentColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText, resourcesProvider)
    private val commentsIcon = ImageView(cell.context).apply {
        setImageDrawable(tinted(R.drawable.msg_msgbubble))
    }
    private val commentsAvatars = AvatarsImageView(cell.context, false).apply {
        setStyle(AvatarsDrawable.STYLE_MESSAGE_SEEN)
        setAvatarsTextSize(dp(22f))
    }
    private val commentsLabel = TextView(cell.context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
        setTextColor(accentColor)
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
    }
    private var commentsLoadingMessage: MessageObject? = null
    private var commentsLoading: LoadingDrawable? = null
    val comments = object : LinearLayout(cell.context) {
        override fun dispatchDraw(canvas: Canvas) {
            drawCommentsLoading(canvas)
            super.dispatchDraw(canvas)
        }
    }.apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(RIPPLE_INSET.toFloat()), 0, dp(RIPPLE_INSET.toFloat()), 0)
        background = Theme.createRadSelectorDrawable(accentColor and 0x19ffffff, 8, 8)
        addView(commentsIcon, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
        addView(commentsAvatars, LayoutHelper.createLinear(0, 24))
        addView(commentsLabel, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 8, 0, 8, 0))
        addView(ImageView(cell.context).apply { setImageDrawable(tinted(R.drawable.msg_arrowright)) })
    }

    var message: MessageObject? = null
        private set
    private var column = 0
    private var animationProgress = 1f
    private var animator: ValueAnimator? = null

    private val hasComments: Boolean
        get() = message?.messageOwner?.replies?.comments == true

    private val reactionsHeight: Int
        get() = if (reactions.isEmpty) 0 else dp(10f) + reactions.height

    private val reactionsGravity: Int
        get() = if (LocaleController.isRTL) Gravity.RIGHT else Gravity.LEFT

    private fun tinted(res: Int) = ContextCompat.getDrawable(cell.context, res)!!.mutate().apply {
        colorFilter = PorterDuffColorFilter(accentColor, PorterDuff.Mode.SRC_IN)
    }

    // an album's reactions and comments live on one of its messages, not necessarily the first
    fun bind(primary: MessageObject, album: List<MessageObject>) {
        val footer = album.firstOrNull {
            it.messageOwner.replies != null || it.messageOwner.reactions?.results?.isNotEmpty() == true
        } ?: primary
        animator?.cancel()
        message = footer
        reactions.setMessage(footer, false, false, resourcesProvider)
        reactions.resetAnimation()
        if (hasComments) bindComments(footer)
    }

    private fun bindComments(footer: MessageObject) {
        val replies = footer.messageOwner.replies
        commentsLabel.text = if (replies.replies == 0) {
            LocaleController.getString(R.string.LeaveAComment)
        } else {
            LocaleController.formatPluralString("CommentsCount", replies.replies)
        }
        val controller = MessagesController.getInstance(footer.currentAccount)
        // repliers missing from the local cache (common in channels not joined) are skipped
        val repliers = replies.recent_repliers.orEmpty().mapNotNull {
            val id = MessageObject.getPeerId(it)
            if (id > 0) controller.getUser(id) else controller.getChat(-id)
        }.take(3)
        for (i in 0 until 3) commentsAvatars.setObject(i, footer.currentAccount, repliers.getOrNull(i))
        commentsAvatars.commitTransition(false)
        commentsAvatars.layoutParams = commentsAvatars.layoutParams.apply {
            width = if (repliers.isEmpty()) 0 else dp(24f + 12f * (repliers.size - 1))
        }
        commentsAvatars.visibility = if (repliers.isEmpty()) View.GONE else View.VISIBLE
        commentsIcon.visibility = if (repliers.isEmpty()) View.VISIBLE else View.GONE
    }

    val isCommentsLoading: Boolean
        get() = commentsLoadingMessage != null && commentsLoadingMessage === message

    fun setCommentsLoading(message: MessageObject?) {
        commentsLoadingMessage = message
        comments.invalidate()
    }

    private fun drawCommentsLoading(canvas: Canvas) {
        var drawable = commentsLoading
        if (isCommentsLoading) {
            if (drawable == null) {
                drawable = LoadingDrawable().apply {
                    setAppearByGradient(true)
                    setRadiiDp(8f)
                }
                commentsLoading = drawable
            } else if (drawable.isDisappeared || drawable.isDisappearing) {
                drawable.reset()
                drawable.resetDisappear()
            }
        } else if (drawable != null && !drawable.isDisappearing && !drawable.isDisappeared) {
            drawable.disappear()
        }
        if (drawable == null || drawable.isDisappeared) return
        drawable.setColors(Theme.multAlpha(accentColor, .05f), Theme.multAlpha(accentColor, .15f))
        drawable.setBounds(0, 0, comments.width, comments.height)
        drawable.draw(canvas)
        comments.invalidate()
    }

    fun measure(column: Int): Int {
        this.column = column
        reactions.measure(column, reactionsGravity)
        comments.measure(
            View.MeasureSpec.makeMeasureSpec(column + dp(RIPPLE_INSET * 2f), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(dp(40f), View.MeasureSpec.EXACTLY),
        )
        return reactionsHeight + if (hasComments) dp(36f) else 0
    }

    fun layout(top: Int, columnStart: Int, width: Int) {
        val rtl = LocaleController.isRTL
        reactions.x = if (rtl) width - columnStart - column else columnStart
        reactions.y = top + dp(10f)
        val commentsTop = top + reactionsHeight + dp(4f)
        val left = (if (rtl) width - columnStart - column else columnStart) - dp(RIPPLE_INSET.toFloat())
        comments.layout(left, commentsTop, left + comments.measuredWidth, commentsTop + comments.measuredHeight)
        val alpha = getAlpha()
        comments.alpha = alpha
        comments.visibility = if (hasComments && alpha > 0f) View.VISIBLE else View.INVISIBLE
    }

    private fun getAlpha(): Float = ((cell.progress - .6f) / .4f).coerceIn(0f, 1f)

    fun draw(canvas: Canvas) {
        val alpha = getAlpha()
        if (alpha <= 0f) return
        if (alpha < 1f) canvas.saveLayerAlpha(0f, 0f, cell.width.toFloat(), cell.height.toFloat(), (255 * alpha).toInt())
        reactions.draw(canvas, animationProgress, null)
        if (alpha < 1f) canvas.restore()
    }

    fun onTouchEvent(event: MotionEvent): Boolean = cell.progress >= 1f && reactions.checkTouchEvent(event)

    fun isInReactions(x: Float, y: Float): Boolean =
        cell.progress >= 1f && !reactions.isEmpty &&
            y >= reactions.y && y <= reactions.y + reactions.height &&
            x >= reactions.x && x <= reactions.x + column

    fun update() {
        reactions.recordDrawingState()
        reactions.setMessage(message ?: return, false, false, resourcesProvider)
        reactions.measure(column, reactionsGravity)
        animator?.cancel()
        if (reactions.animateChange()) {
            animationProgress = 0f
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                addUpdateListener {
                    animationProgress = it.animatedValue as Float
                    cell.invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        animationProgress = 1f
                        reactions.resetAnimation()
                        cell.invalidate()
                    }
                })
                duration = 250
                interpolator = CubicBezierInterpolator.DEFAULT
                start()
            }
        }
        cell.requestLayout()
        cell.invalidate()
    }

    companion object {
        private const val RIPPLE_INSET = 8
    }
}
