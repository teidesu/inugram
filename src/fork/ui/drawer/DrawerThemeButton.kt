package desu.inugram.ui.drawer

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Choreographer
import android.view.View
import android.view.ViewOutlineProvider
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import desu.inugram.helpers.dialogs.DrawerHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.DrawerLayoutContainer
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.RLottieDrawable
import org.telegram.ui.Components.RLottieImageView
import org.telegram.ui.ThemeActivity

class DrawerThemeButton(
    context: Context,
    private val drawerLayoutContainer: DrawerLayoutContainer,
) : RLottieImageView(context), NotificationCenter.NotificationCenterDelegate {

    private var currentIconColor: Int? = null
    private var iconColorAnimator: ValueAnimator? = null
    private var pendingCrossfadeFrom: Int? = null

    companion object {
        const val SIZE_DP = 48

        // Shared across instances so the animation state persists when the drawer is rebuilt.
        private var sunDrawable: RLottieDrawable? = null
    }

    init {
        val playDrawable = sunDrawable == null
        if (playDrawable) {
            sunDrawable = RLottieDrawable(R.raw.sun, AndroidUtilities.dp(28f), AndroidUtilities.dp(28f), true, null)
            sunDrawable!!.setPlayInDirectionOfCustomEndFrame(true)
            if (Theme.isCurrentThemeDay()) {
                sunDrawable!!.setCustomEndFrame(0)
                sunDrawable!!.setCurrentFrame(0)
            } else {
                sunDrawable!!.setCurrentFrame(35)
                sunDrawable!!.setCustomEndFrame(36)
            }
        }
        isFocusable = true
        scaleType = ImageView.ScaleType.CENTER
        elevation = AndroidUtilities.dpf2(1f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            outlineAmbientShadowColor = 0x40000000.toInt()
            outlineSpotShadowColor = 0x40000000.toInt()
        }
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setOval(0, 0, view.width, view.height)
            }
        }
        setAnimation(sunDrawable)
        updateColors()
        if (!playDrawable && sunDrawable!!.customEndFrame != sunDrawable!!.currentFrame) {
            playAnimation()
        }

        setOnClickListener { DrawerHelper.toggleNightMode(this, drawerLayoutContainer, this) }
        setOnLongClickListener {
            drawerLayoutContainer.inu_drawer?.closeDrawer(false)
            drawerLayoutContainer.parentActionBarLayout.presentFragment(ThemeActivity(ThemeActivity.THEME_TYPE_BASIC))
            true
        }
    }

    /** Plays the sun/moon morph, then runs [post], which posts the theme switch with this view as its icon. */
    fun playSwitch(toDark: Boolean, post: () -> Unit) {
        sunDrawable!!.setCustomEndFrame(if (toDark) 36 else 0)
        if (toDark) {
            playAnimation()
            post()
            return
        }
        // dark→light: hide icon and wait for a composed frame before snapshot, otherwise
        // PixelCopy reads the prior surfaceflinger buffer and old sun bleeds through.
        // Floating sun overlay (sourceView path in LaunchActivity) renders the morph on top.
        val fromColor = currentIconColor
        pendingCrossfadeFrom = fromColor
        if (fromColor != null) {
            sunDrawable!!.colorFilter = PorterDuffColorFilter(fromColor, PorterDuff.Mode.SRC_IN)
        }
        visibility = INVISIBLE
        Choreographer.getInstance().postFrameCallback {
            Choreographer.getInstance().postFrameCallback {
                playAnimation()
                post()
            }
        }
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.text = if (Theme.isCurrentThemeDark())
            LocaleController.getString(R.string.AccDescrSwitchToDayTheme)
        else
            LocaleController.getString(R.string.AccDescrSwitchToNightTheme)
    }

    fun updateColors() {
        background = Theme.createSimpleSelectorCircleDrawable(
            AndroidUtilities.dp(SIZE_DP.toFloat()),
            DrawerHelper.getTonalColor(),
            Theme.getColor(Theme.key_listSelector),
        )
        (background as? RippleDrawable)?.let { Theme.setRippleDrawableForceSoftware(it) }
    }

    fun updateSunDrawable(toDark: Boolean) {
        sunDrawable?.setCustomEndFrame(if (toDark) 36 else 0)
        playAnimation()
    }

    private fun startIconColorCrossfade(from: Int, to: Int) {
        iconColorAnimator?.cancel()
        sunDrawable?.colorFilter = PorterDuffColorFilter(from, PorterDuff.Mode.SRC_IN)
        iconColorAnimator = ValueAnimator.ofObject(ArgbEvaluator(), from, to).apply {
            duration = 400
            addUpdateListener {
                sunDrawable?.colorFilter = PorterDuffColorFilter(it.animatedValue as Int, PorterDuff.Mode.SRC_IN)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) {
                    if (iconColorAnimator === a) iconColorAnimator = null
                    sunDrawable?.colorFilter = PorterDuffColorFilter(to, PorterDuff.Mode.SRC_IN)
                }
            })
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val iconColor = Theme.getColor(Theme.key_chats_menuItemIcon)
        if (currentIconColor == null || currentIconColor != iconColor) {
            val prev = currentIconColor
            currentIconColor = iconColor
            val crossfadeFrom = pendingCrossfadeFrom ?: prev
            if (pendingCrossfadeFrom != null && crossfadeFrom != null && crossfadeFrom != iconColor) {
                pendingCrossfadeFrom = null
                startIconColorCrossfade(crossfadeFrom, iconColor)
            } else if (iconColorAnimator == null && pendingCrossfadeFrom == null) {
                sunDrawable!!.colorFilter = PorterDuffColorFilter(iconColor, PorterDuff.Mode.SRC_IN)
            }
        }
        super.onDraw(canvas)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.needSetDayNightTheme)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.needSetDayNightTheme)
    }

    override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
        if (id == NotificationCenter.needSetDayNightTheme) {
            currentIconColor = null
            invalidate()
        }
    }
}
