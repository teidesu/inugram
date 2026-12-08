package desu.inugram.ui.drawer

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.util.Property
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.accessibility.AccessibilityEvent
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.annotation.Keep
import androidx.core.graphics.ColorUtils
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import desu.inugram.InuConfig
import desu.inugram.helpers.dialogs.DrawerHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.DrawerLayoutContainer
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.DialogsActivity
import org.telegram.ui.LaunchActivity
import org.telegram.ui.MainTabsActivity
import kotlin.math.roundToInt

/**
 * Old Layout side drawer mechanics for [DrawerLayoutContainer]: swipe
 * tracking, open/close animation, scrim rendering. Ported from
 * 11.14.1's stock DrawerLayoutContainer so the stock patch stays a thin set of
 * delegating overrides instead of carrying the whole state machine.
 */
class DrawerSwipeController(private val host: DrawerLayoutContainer) {

    private var drawerLayout: FrameLayout? = null
    private var drawerListView: View? = null
    private var floating = false
    private var drawerPosition: Float = 0f
    private var drawerOpened: Boolean = false
    private var allowOpenDrawer: Boolean = false
    private var maybeStartTracking: Boolean = false
    private var startedTracking: Boolean = false
    private var downOnScrim: Boolean = false
    private var startedTrackingX: Int = 0
    private var startedTrackingY: Int = 0
    private var startedTrackingPointerId: Int = 0
    private var velocityTracker: VelocityTracker? = null
    private var beginTrackingSent: Boolean = false
    private var currentAnimation: AnimatorSet? = null
    private var backAnimation: ValueAnimator? = null
    private var backProgress = 0f
    private var backLeftSwipeEdge = true
    private var scrimOpacity: Float = 0f
    private val scrimPaint = Paint()
    private val cornerOutlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            val radius = AndroidUtilities.dpf2(CORNER_RADIUS_DP)
            outline.setRoundRect(-radius.toInt(), 0, view.width, view.height, radius)
        }
    }
    private val exclusionRect = Rect()
    private val exclusionRects = listOf(exclusionRect)
    private val hostLocation = IntArray(2)
    private val tabsLocation = IntArray(2)

    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        updateGestureExclusion()
        true
    }

    private val attachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            v.viewTreeObserver.addOnPreDrawListener(preDrawListener)
        }

        override fun onViewDetachedFromWindow(v: View) {
            val observer = v.viewTreeObserver
            if (observer.isAlive) observer.removeOnPreDrawListener(preDrawListener)
        }
    }

    val isDrawerOpened: Boolean get() = drawerOpened

    val isDrawerVisible: Boolean get() = drawerPosition > 0f

    val drawerWidth: Int get() = drawerLayout?.measuredWidth ?: 0

    val canOpenFromBackGesture: Boolean
        get() = allowOpenDrawer && !drawerOpened && drawerPosition == 0f &&
            drawerWidth > 0 && canTrackGesture() &&
            (getVisibleFragment() as? DialogsActivity)?.actionBar?.isActionModeShowed != true

    fun dragDrawerTo(value: Float) {
        cancelCurrentAnimation()
        setDrawerPosition(value)
    }

    /** A [floating] drawer is a see-through full-height panel that draws its own card, so the content stays visible beside it. */
    fun setDrawerLayout(layout: FrameLayout, listView: View, lp: FrameLayout.LayoutParams, floating: Boolean) {
        drawerLayout = layout
        drawerListView = listView
        this.floating = floating
        host.addView(drawerLayout, lp)
        drawerLayout!!.visibility = View.INVISIBLE
        if (!floating) {
            layout.outlineProvider = cornerOutlineProvider
            layout.clipToOutline = true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            host.addOnAttachStateChangeListener(attachListener)
            if (host.isAttachedToWindow) host.viewTreeObserver.addOnPreDrawListener(preDrawListener)
        }
    }

    fun detach() {
        backAnimation?.cancel()
        backAnimation = null
        cancelCurrentAnimation()
        setAllowOpenDrawer(false, false)
        host.removeView(drawerLayout)
        drawerLayout = null
        drawerListView = null
        velocityTracker?.recycle()
        velocityTracker = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            host.removeOnAttachStateChangeListener(attachListener)
            host.viewTreeObserver.removeOnPreDrawListener(preDrawListener)
        }
    }

    fun isDrawerChild(child: View?): Boolean = child != null && child == drawerLayout

    fun setAllowOpenDrawer(value: Boolean, animated: Boolean) {
        allowOpenDrawer = value
        if (!allowOpenDrawer && drawerPosition != 0f) {
            if (!animated) {
                DrawerHelper.dismissStatusPopup()
                setDrawerPosition(0f); onDrawerAnimationEnd(false)
            } else closeDrawer(true)
        }
        updateGestureExclusion()
    }

    @Keep
    fun setDrawerPosition(value: Float) {
        val layout = drawerLayout ?: return
        if (drawerPosition == 0f && value > 0f) DrawerHelper.notifyDataChanged()
        drawerPosition = maxOf(0f, minOf(value, layout.measuredWidth.toFloat()))
        layout.translationX = layout.measuredWidth - (layout.measuredWidth - drawerPosition) * layout.scaleX
        if (drawerPosition > 0 && drawerListView != null && drawerListView!!.visibility != View.VISIBLE) {
            drawerListView!!.visibility = View.VISIBLE
        }
        layout.visibility = if (drawerPosition > 0) View.VISIBLE else View.INVISIBLE
        scrimOpacity = drawerPosition / layout.measuredWidth.toFloat()
        host.invalidate()
    }

    fun openDrawer(fast: Boolean) {
        val layout = drawerLayout ?: return
        if (!allowOpenDrawer) return
        cancelCurrentAnimation()
        val animatorSet = AnimatorSet()
        animatorSet.playTogether(ObjectAnimator.ofFloat(this, DRAWER_POSITION, layout.measuredWidth.toFloat()))
        animatorSet.interpolator = DecelerateInterpolator()
        animatorSet.duration = if (fast) maxOf((200f / layout.measuredWidth * (layout.measuredWidth - drawerPosition)).toInt(), 50).toLong() else 250L
        animatorSet.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(a: Animator) {
                onDrawerAnimationEnd(true)
            }
        })
        animatorSet.start()
        currentAnimation = animatorSet
    }

    fun closeDrawer(fast: Boolean) {
        val layout = drawerLayout ?: return
        val duration = if (fast) maxOf((200f / layout.measuredWidth * drawerPosition).toInt(), 50).toLong() else 250L
        animateClose(duration, DecelerateInterpolator())
    }

    // mirrors MDC MaterialSideContainerBackHelper
    fun updateBackProgress(progress: Float, leftSwipeEdge: Boolean) {
        backAnimation?.cancel()
        backAnimation = null
        applyBackProgress(progress, leftSwipeEdge)
    }

    fun cancelBackProgress() {
        backAnimation?.cancel()
        backAnimation = ValueAnimator.ofFloat(backProgress, 0f).apply {
            duration = BACK_CANCEL_DURATION
            addUpdateListener { applyBackProgress(it.animatedValue as Float, backLeftSwipeEdge) }
            start()
        }
    }

    fun finishBackProgress(rawProgress: Float) {
        backAnimation?.cancel()
        backAnimation = null
        val duration = BACK_HIDE_DURATION_MAX + (BACK_HIDE_DURATION_MIN - BACK_HIDE_DURATION_MAX) * rawProgress
        animateClose(duration.toLong(), FastOutSlowInInterpolator())
    }

    private fun applyBackProgress(progress: Float, leftSwipeEdge: Boolean) {
        backProgress = progress
        backLeftSwipeEdge = leftSwipeEdge
        val layout = drawerLayout ?: return
        if (progress == 0f) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) layout.resetPivot()
            layout.scaleX = 1f
            layout.scaleY = 1f
            for (i in 0 until layout.childCount) {
                val child = layout.getChildAt(i)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) child.resetPivot()
                child.scaleX = 1f
                child.scaleY = 1f
            }
            setListOverscan(0)
            setDrawerPosition(drawerPosition)
            return
        }
        val width = layout.width
        val height = layout.height
        if (width <= 0 || height <= 0) return
        val scaleXDelta = progress * if (leftSwipeEdge) {
            AndroidUtilities.dpf2(BACK_GROW_X_DP) / width
        } else {
            -AndroidUtilities.dpf2(BACK_SHRINK_X_DP) / width
        }
        val scaleX = 1f + scaleXDelta
        val scaleY = 1f - progress * AndroidUtilities.dpf2(BACK_SHRINK_Y_DP) / height
        layout.pivotX = 0f
        layout.pivotY = height / 2f
        layout.scaleX = scaleX
        layout.scaleY = scaleY
        val childScaleX = if (leftSwipeEdge) 1f - scaleXDelta else 1f
        val contentScaleY = scaleX / scaleY * childScaleX
        setListOverscan(when {
            floating -> 0
            InuConfig.DRAWER_BOTTOM_ACCOUNTS.value -> (height / contentScaleY - height).roundToInt()
            leftSwipeEdge -> 0
            else -> {
                val maxScaleX = 1f - AndroidUtilities.dpf2(BACK_SHRINK_X_DP) / width
                val maxScaleY = 1f - AndroidUtilities.dpf2(BACK_SHRINK_Y_DP) / height
                maxOf(0, (height * (maxScaleY - maxScaleX) / maxScaleX).toInt() + 1)
            }
        })
        for (i in 0 until layout.childCount) {
            val child = layout.getChildAt(i)
            child.pivotX = (width - child.right + child.width).toFloat()
            val gravity = (child.layoutParams as? FrameLayout.LayoutParams)?.gravity ?: 0
            child.pivotY = if (gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.BOTTOM) {
                (height - child.top).toFloat()
            } else {
                -child.top.toFloat()
            }
            child.scaleX = childScaleX
            child.scaleY = contentScaleY
        }
        setDrawerPosition(drawerPosition)
    }

    private fun setListOverscan(overscan: Int) {
        val list = drawerListView ?: return
        val lp = list.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        if (lp.bottomMargin == -overscan) return
        lp.bottomMargin = -overscan
        list.layoutParams = lp
    }

    private fun animateClose(duration: Long, interpolator: TimeInterpolator) {
        DrawerHelper.dismissStatusPopup()
        cancelCurrentAnimation()
        val animatorSet = AnimatorSet()
        animatorSet.playTogether(ObjectAnimator.ofFloat(this, DRAWER_POSITION, 0f))
        animatorSet.interpolator = interpolator
        animatorSet.duration = duration
        animatorSet.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(a: Animator) {
                onDrawerAnimationEnd(false)
            }
        })
        animatorSet.start()
        currentAnimation = animatorSet
    }

    private fun cancelCurrentAnimation() {
        currentAnimation?.cancel()
        currentAnimation = null
    }

    private fun onDrawerAnimationEnd(opened: Boolean) {
        if (!opened && backProgress != 0f) applyBackProgress(0f, backLeftSwipeEdge)
        startedTracking = false
        currentAnimation = null
        drawerOpened = opened
        host.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        syncStatusBar(opened)
        updateGestureExclusion()
    }

    private fun syncStatusBar(opened: Boolean) {
        val activity = host.context as? LaunchActivity ?: return
        if (opened) {
            AndroidUtilities.setLightStatusBar(
                activity.window,
                ColorUtils.calculateLuminance(Theme.getColor(Theme.key_chats_menuBackground)) > 0.7,
            )
        } else {
            activity.checkSystemBarColors(false, true, false)
        }
    }

    /**
     * Once the drawer is open (or mid-drag) gestures must keep working to close it.
     * Forum (right-sliding container) owns the left-edge swipe to close itself —
     * yield fully there. Non-first folder tab owns horizontal swipe for tab paging,
     * but we still allow drawer from a thin edge zone — see [tabsOwnHorizontalSwipe].
     */
    private fun canTrackGesture(): Boolean {
        if (drawerOpened || drawerPosition > 0) return true
        if (host.parentActionBarLayout.fragmentStack.size != 1) return false
        val top = getVisibleFragment()
        if (top is DialogsActivity) {
            if (top.searchIsShowed) return false
            if (top.rightSlidingDialogContainer?.hasFragment() == true) return false
        }
        return true
    }

    /** Unwraps the bottom tabs pager, whose pages are fragments in their own right. */
    private fun getVisibleFragment(): BaseFragment? {
        val top = host.parentActionBarLayout.lastFragment
        return if (top is MainTabsActivity) top.currentVisibleFragment else top
    }

    private fun tabsOwnHorizontalSwipe(): Boolean {
        val mainTabs = host.parentActionBarLayout.lastFragment as? MainTabsActivity
        if (mainTabs != null) {
            if (isTrackingStartOver(mainTabs.tabsView)) return false
            if (mainTabs.viewPager?.currentPosition != 0) return true
        }
        val top = getVisibleFragment() as? DialogsActivity ?: return false
        val tabs = top.filterTabsView ?: return false
        return tabs.visibility == View.VISIBLE && !tabs.isFirstTabSelected
    }

    private fun isTrackingStartOver(view: View?): Boolean {
        if (view == null || !view.isShown) return false
        host.getLocationOnScreen(hostLocation)
        view.getLocationOnScreen(tabsLocation)
        val x = startedTrackingX + hostLocation[0] - tabsLocation[0]
        val y = startedTrackingY + hostLocation[1] - tabsLocation[1]
        return x in 0 until view.width && y in 0 until view.height
    }

    /**
     * Hand the left edge back to the drawer instead of the system back gesture.
     * The platform honours at most 200dp of exclusion per edge (consumed
     * bottom-up, `config_systemGestureExclusionLimitDp`), so the band is anchored
     * above the navigation bar rather than spanning the whole screen.
     *
     * Pushed unconditionally rather than diffed against a local cache: a detach /
     * reattach or a new ViewRootImpl drops the registration silently, and the
     * platform already coalesces unchanged rect lists before reporting them to WM.
     */
    private fun updateGestureExclusion() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val height = host.height
        if (!allowOpenDrawer || height <= 0 || !canTrackGesture()) {
            host.systemGestureExclusionRects = emptyList()
            return
        }
        val bottom = maxOf(0, height - AndroidUtilities.navigationBarHeight)
        exclusionRect.set(
            0,
            maxOf(0, bottom - AndroidUtilities.dp(EXCLUSION_HEIGHT_DP.toFloat())),
            AndroidUtilities.dp(EDGE_SAFE_ZONE_DP.toFloat()),
            bottom,
        )
        host.systemGestureExclusionRects = exclusionRects
    }

    fun onTouchEvent(ev: MotionEvent?): Boolean {
        val layout = drawerLayout
        if (layout == null || host.parentActionBarLayout.checkTransitionAnimation()) {
            // A fragment transition mid-drag aborts the gesture; drop the stale
            // tracking state so the next gesture doesn't resume from it.
            downOnScrim = false
            if (startedTracking || maybeStartTracking) {
                startedTracking = false
                maybeStartTracking = false
                velocityTracker?.recycle()
                velocityTracker = null
            }
            return false
        }
        if (ev != null && ev.action == MotionEvent.ACTION_DOWN && !startedTracking && maybeStartTracking) {
            // Fresh gesture, yet maybeStartTracking is still set: the previous
            // gesture's ACTION_UP never reached us — a child (the folder pager)
            // claimed it via requestDisallowInterceptTouchEvent, so our intercept
            // stopped being polled mid-gesture. Drop the stale state, else the
            // DOWN below won't re-init tracking and this swipe-to-open is eaten.
            maybeStartTracking = false
            velocityTracker?.recycle()
            velocityTracker = null
        }
        if (ev != null && ev.action == MotionEvent.ACTION_DOWN) downOnScrim = isDrawerVisible && ev.x > drawerPosition
        if (downOnScrim && ev?.action == MotionEvent.ACTION_UP) {
            downOnScrim = false
            maybeStartTracking = false
            velocityTracker?.recycle()
            velocityTracker = null
            closeDrawer(false)
            return true
        }
        if (allowOpenDrawer && canTrackGesture()) {
            if (ev != null && (ev.action == MotionEvent.ACTION_DOWN || ev.action == MotionEvent.ACTION_MOVE)
                && !startedTracking && !maybeStartTracking
            ) {
                startedTrackingX = ev.x.toInt()
                startedTrackingY = ev.y.toInt()
                startedTrackingPointerId = ev.getPointerId(0)
                maybeStartTracking = true
                cancelCurrentAnimation()
                // Seed velocity tracker from DOWN — otherwise a short fast fling
                // (DOWN → 1 MOVE → UP) computes ~0 velocity and the drawer snaps back.
                if (velocityTracker == null) velocityTracker = VelocityTracker.obtain()
                else velocityTracker!!.clear()
                velocityTracker!!.addMovement(ev)
            } else if (ev != null && ev.action == MotionEvent.ACTION_MOVE
                && ev.getPointerId(0) == startedTrackingPointerId
            ) {
                if (velocityTracker == null) velocityTracker = VelocityTracker.obtain()
                velocityTracker!!.addMovement(ev)
                val dx = ev.x - startedTrackingX
                val dy = Math.abs(ev.y - startedTrackingY)
                val inEdgeZone = startedTrackingX <= AndroidUtilities.dp(EDGE_SAFE_ZONE_DP.toFloat())
                // Edge-zone swipes skip the angle check entirely (gesture-nav swipes
                // come at any angle); mid-screen keeps stock strict ~18° so vertical
                // scrolls with rightward drift aren't hijacked.
                val openAngleOk = inEdgeZone || dx / 3f > dy
                val openSwipe = dx > 0 && openAngleOk && Math.abs(dx) >= AndroidUtilities.getPixelsInCM(0.2f, true)
                    && (downOnScrim || inEdgeZone || !tabsOwnHorizontalSwipe())
                val closeSwipe = isDrawerVisible && dx < 0 && Math.abs(dx) >= dy && Math.abs(dx) >= AndroidUtilities.getPixelsInCM(0.4f, true)
                if (maybeStartTracking && !startedTracking && (openSwipe || closeSwipe)) {
                    maybeStartTracking = false
                    startedTracking = true
                    downOnScrim = false
                    beginTrackingSent = false
                    // Apply accumulated dx in-line — a fast fling that crosses the
                    // threshold in one MOVE otherwise wouldn't move the drawer at
                    // all before UP arrives.
                    setDrawerPosition(drawerPosition + dx)
                    startedTrackingX = ev.x.toInt()
                    host.requestDisallowInterceptTouchEvent(true)
                } else if (startedTracking) {
                    if (!beginTrackingSent) {
                        beginTrackingSent = true
                    }
                    setDrawerPosition(drawerPosition + dx)
                    startedTrackingX = ev.x.toInt()
                }
            } else if (ev == null || ev.getPointerId(0) == startedTrackingPointerId
                && (ev.action == MotionEvent.ACTION_CANCEL
                    || ev.action == MotionEvent.ACTION_UP
                    || ev.action == MotionEvent.ACTION_POINTER_UP)
            ) {
                if (velocityTracker == null) velocityTracker = VelocityTracker.obtain()
                if (ev != null) velocityTracker!!.addMovement(ev)
                velocityTracker!!.computeCurrentVelocity(1000)
                if (startedTracking || (drawerPosition != 0f && drawerPosition != layout.measuredWidth.toFloat())) {
                    val velX = velocityTracker!!.xVelocity
                    val velY = velocityTracker!!.yVelocity
                    val back = drawerPosition < layout.measuredWidth / 2f
                        && (velX < 3500 || Math.abs(velX) < Math.abs(velY))
                        || velX < 0 && Math.abs(velX) >= 3500
                    if (!back) openDrawer(!drawerOpened && Math.abs(velX) >= 3500)
                    else closeDrawer(drawerOpened && Math.abs(velX) >= 3500)
                }
                startedTracking = false
                maybeStartTracking = false
                velocityTracker?.recycle()
                velocityTracker = null
            }
        } else {
            if (ev == null || ev.getPointerId(0) == startedTrackingPointerId
                && (ev.action == MotionEvent.ACTION_CANCEL
                    || ev.action == MotionEvent.ACTION_UP
                    || ev.action == MotionEvent.ACTION_POINTER_UP)
            ) {
                startedTracking = false
                maybeStartTracking = false
                velocityTracker?.recycle()
                velocityTracker = null
            }
        }
        return startedTracking || downOnScrim
    }

    /**
     * A descendant claimed the gesture via requestDisallowInterceptTouchEvent.
     * If we weren't already tracking, run the settle path: a touch that lands
     * mid-animation cancels currentAnimation via the ACTION_DOWN branch above,
     * then the child eats every subsequent event — so without this, the drawer
     * freezes at the in-between position because we never see ACTION_UP.
     * Guarded so the controller's own self-disallow (after it wins the gesture)
     * doesn't immediately settle out of a valid drag.
     */
    fun onParentDisallowIntercept() {
        if (startedTracking) return
        onTouchEvent(null)
    }

    fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        if (drawerLayout == null) {
            return host.inu_superDrawChild(canvas, child, drawingTime)
        }
        val height = host.height
        val drawingContent = child != drawerLayout
        var lastVisibleChild = 0
        var clipLeft = 0
        val clipRight = host.width

        val restoreCount = canvas.save()
        if (drawingContent) {
            val childCount = host.childCount
            for (i in 0 until childCount) {
                val v = host.getChildAt(i)
                if (v.visibility == View.VISIBLE && v != drawerLayout) {
                    lastVisibleChild = i
                }
                if (floating || v == child || v.visibility != View.VISIBLE || v != drawerLayout || v.height < height || v.scaleY != 1f) {
                    continue
                }
                val vright = Math.ceil(v.x.toDouble()).toInt() + v.measuredWidth
                if (vright > clipLeft) clipLeft = vright
            }
            if (clipLeft != 0) {
                clipLeft -= AndroidUtilities.dp(CORNER_RADIUS_DP)
                canvas.clipRect(clipLeft, 0, clipRight, host.height)
            }
        }
        val result = host.inu_superDrawChild(canvas, child, drawingTime)
        canvas.restoreToCount(restoreCount)

        if (scrimOpacity > 0 && drawingContent) {
            if (host.indexOfChild(child) == lastVisibleChild) {
                scrimPaint.color = (0x52 * scrimOpacity).toInt() shl 24
                canvas.drawRect(clipLeft.toFloat(), 0f, clipRight.toFloat(), host.height.toFloat(), scrimPaint)
            }
        }
        return result
    }

    companion object {
        private const val EDGE_SAFE_ZONE_DP = 25
        private const val EXCLUSION_HEIGHT_DP = 200
        private const val CORNER_RADIUS_DP = 16f
        private const val BACK_GROW_X_DP = 12f
        private const val BACK_SHRINK_X_DP = 24f
        private const val BACK_SHRINK_Y_DP = 48f
        private const val BACK_HIDE_DURATION_MAX = 300f
        private const val BACK_HIDE_DURATION_MIN = 150f
        private const val BACK_CANCEL_DURATION = 100L

        // ObjectAnimator with a string property name uses JavaBeans naming; an
        // explicit Property bypasses that.
        @JvmField
        val DRAWER_POSITION: Property<DrawerSwipeController, Float> =
            object : Property<DrawerSwipeController, Float>(Float::class.java, "drawerPosition") {
                override fun get(o: DrawerSwipeController): Float = o.drawerPosition
                override fun set(o: DrawerSwipeController, v: Float) {
                    o.setDrawerPosition(v)
                }
            }
    }
}
