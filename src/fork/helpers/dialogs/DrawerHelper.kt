package desu.inugram.helpers.dialogs

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import desu.inugram.InuConfig
// #if PLUGINS
import desu.inugram.helpers.plugins.ui.ActionRow
import desu.inugram.helpers.plugins.ui.ActionSurface
import desu.inugram.helpers.plugins.ui.PluginActions
import desu.inugram.helpers.plugins.ui.PluginIcons
import desu.inugram.ui.settings.PluginsActivity
// #endif
import desu.inugram.helpers.dialogs.DrawerHelper.setupMainFragment
import desu.inugram.helpers.update.UpdateHelper
import desu.inugram.ui.drawer.DrawerAccountsView
import desu.inugram.ui.drawer.DrawerLayoutAdapter
import desu.inugram.ui.drawer.DrawerProfileCell
import org.telegram.ui.Components.chat.layouts.ChatActivityFadeView
import desu.inugram.ui.drawer.DrawerSwipeController
import desu.inugram.ui.drawer.DrawerSwitchCell
import desu.inugram.ui.drawer.DrawerThemeButton
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.BuildVars
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.DialogObject
import org.telegram.messenger.FileLoader
import org.telegram.messenger.ImageLoader
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.tl.TL_stars
import org.telegram.ui.AccountFrozenAlert
import org.telegram.ui.ActionBar.DrawerLayoutContainer
import org.telegram.ui.ActionBar.INavigationLayout
import org.telegram.ui.ActionBar.MenuDrawable
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ActionIntroActivity
import org.telegram.ui.CallLogActivity
import org.telegram.ui.ChannelCreateActivity
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.AnimatedEmojiDrawable
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.RecyclerListView
import org.telegram.ui.ContactsActivity
import org.telegram.ui.DialogsActivity
import org.telegram.ui.GroupCreateActivity
import org.telegram.ui.IUpdateLayout
import org.telegram.ui.LaunchActivity
import org.telegram.ui.MainTabsActivity
import org.telegram.ui.NewsActivity
import org.telegram.ui.ProfileActivity
import org.telegram.ui.ProxyListActivity
import org.telegram.ui.SelectAnimatedEmojiDialog
import org.telegram.ui.SettingsActivity
import org.telegram.ui.ThemeActivity
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Stars.StarGiftSheet
import org.telegram.ui.Stars.StarsController
import org.telegram.ui.UpdateLayoutWrapper
import java.util.Collections
import java.util.WeakHashMap

@SuppressLint("StaticFieldLeak")
object DrawerHelper {

    private var adapter: DrawerLayoutAdapter? = null
    private var sideMenu: RecyclerListView? = null
    private var sideMenuContainer: FrameLayout? = null
    private var accountsView: DrawerAccountsView? = null
    private var themeButton: DrawerThemeButton? = null
    private var drawerColumn: LinearLayout? = null
    private var drawerCard: FrameLayout? = null
    private var fadeView: ChatActivityFadeView? = null
    private var themeObserver: NotificationCenter.NotificationCenterDelegate? = null
    private var proxyObserver: NotificationCenter.NotificationCenterDelegate? = null
    private var updateLayout: IUpdateLayout? = null
    private var updateObserver: NotificationCenter.NotificationCenterDelegate? = null
    private val menuDrawables = Collections.newSetFromMap(WeakHashMap<MenuDrawable, Boolean>())
    private var statusPopup: SelectAnimatedEmojiDialog.SelectAnimatedEmojiDialogWindow? = null

    /** Root fragment on startup: stock `addFragmentToStack` + navigation drawer wiring. */
    @JvmStatic
    fun setupMainFragment(activity: LaunchActivity, layout: INavigationLayout, dlc: DrawerLayoutContainer) {
        layout.addFragmentToStack(MainTabsActivity())
        if (InuConfig.NAVIGATION_DRAWER.value) setup(activity, dlc, layout)
    }

    /**
     * Wire the side drawer onto the activity's container once (idempotent), or
     * refresh its contents if already wired. Needed for login/relogin flows that
     * present the main fragment outside [setupMainFragment] — without this the
     * post-login main fragment has no drawer.
     */
    @JvmStatic
    fun ensureSetup(layout: INavigationLayout?) {
        if (!InuConfig.NAVIGATION_DRAWER.value || layout == null) return
        val dlc = layout.drawerLayoutContainer ?: return
        if (dlc.inu_drawer == null) {
            setup(dlc.context, dlc, layout)
        } else {
            notifyDataChanged()
            refreshUpdateState()
        }
    }

    fun setEnabled(layout: INavigationLayout?, enabled: Boolean): Boolean {
        InuConfig.NAVIGATION_DRAWER.value = enabled
        if (enabled) ensureSetup(layout) else teardown(layout)
        return enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && InuConfig.DRAWER_BACK_GESTURE.value
    }

    @JvmStatic
    fun teardown(layout: INavigationLayout?) {
        val dlc = layout?.drawerLayoutContainer ?: return
        val controller = dlc.inu_drawer ?: return
        controller.detach()
        dlc.inu_drawer = null
        adapter = null
        sideMenu = null
        sideMenuContainer = null
        accountsView = null
        themeButton = null
        drawerColumn = null
        drawerCard = null
        fadeView = null
        updateLayout = null
        menuDrawables.clear()
    }

    fun refreshUpdateState() {
        if (!InuConfig.NAVIGATION_DRAWER.value) return
        updateLayout?.updateAppUpdateViews(UserConfig.selectedAccount, false)
        applyInsets()
        refreshMenuButton(false)
    }

    @JvmStatic
    fun setup(
        context: Context,
        drawerLayoutContainer: DrawerLayoutContainer,
        actionBarLayout: INavigationLayout,
    ) {
        // #if PLUGINS
        watchGlobalActions()
        // #endif
        val sm = object : RecyclerListView(context) {
            // the account block handles its own touches; selecting it as a row presses every account inside
            override fun allowSelectChildAtPosition(child: View) = child !is DrawerAccountsView
        }
        val accountsAtBottom = InuConfig.DRAWER_BOTTOM_ACCOUNTS.value
        val floating = isFloating
        sm.layoutManager = LinearLayoutManager(context).apply {
            reverseLayout = accountsAtBottom && InuConfig.DRAWER_ITEMS_AT_BOTTOM.value
        }
        val accounts = DrawerAccountsView(context, drawerLayoutContainer)
        accountsView = accounts
        val newAdapter = DrawerLayoutAdapter(context, if (accountsAtBottom) null else accounts) { itemId, switchView, checked ->
            if (itemId == ITEM_NIGHT_MODE) toggleNightMode(switchView, drawerLayoutContainer) else applyProxyEnabled(checked)
        }
        adapter = newAdapter
        sideMenu = sm
        sm.adapter = newAdapter
        // the header is a single view instance, so it can't get a second holder for a change animation
        (sm.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
        sm.setVerticalScrollBarEnabled(false)
        sm.clipToPadding = false
        sm.setPadding(dp(12f), 0, dp(12f), 0)
        sm.setSelectorRadius(dp(24f))
        if (accountsAtBottom) {
            sm.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = updateBottomFade()
            })
        }
        applySideMenuColors(sm)

        sm.setOnItemClickListener { view, position ->
            handleItemClick(position, view, drawerLayoutContainer, actionBarLayout, newAdapter)
        }
        // #if PLUGINS
        sm.setOnItemLongClickListener { _, position ->
            val itemId = newAdapter.getId(position)
            if (itemId < PluginActions.OPTION_BASE) return@setOnItemLongClickListener false
            val row = PluginActions.rowAt(globalActionRows, itemId) ?: return@setOnItemLongClickListener false
            val dispatched = PluginActions.dispatch(row, ActionSurface.global(UserConfig.selectedAccount), true)
            if (dispatched) drawerLayoutContainer.inu_drawer?.closeDrawer(false)
            dispatched
        }
        // #endif

        // sized by the list alone: the fade takes all the height it is offered, which would stretch the floating card
        val menuFrame = object : FrameLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                measureChild(sm, widthMeasureSpec, heightMeasureSpec)
                val width = resolveSize(sm.measuredWidth, widthMeasureSpec)
                val height = resolveSize(sm.measuredHeight, heightMeasureSpec)
                setMeasuredDimension(width, height)
                for (i in 0 until childCount) {
                    val child = getChildAt(i)
                    child.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
                }
            }
        }
        menuFrame.addView(sm, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val fade = ChatActivityFadeView(context)
        fade.setupColorKey(Theme.key_chats_menuBackground)
        fade.setFadeHeightTop(dp(24f))
        fadeView = fade
        menuFrame.addView(fade, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val column = object : LinearLayout(context) {
            // a weighted child gets the full height in the non-exact pass, and recyclerview lays the reversed menu out
            // at that size, keeping those offsets after the exact pass shrinks it
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                if (!accountsAtBottom || MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.AT_MOST) {
                    super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                    return
                }
                measureChildWithMargins(accounts, widthMeasureSpec, 0, heightMeasureSpec, 0)
                val available = MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom - accounts.measuredHeight
                menuFrame.measure(
                    getChildMeasureSpec(widthMeasureSpec, paddingLeft + paddingRight, ViewGroup.LayoutParams.MATCH_PARENT),
                    MeasureSpec.makeMeasureSpec(maxOf(0, available), MeasureSpec.AT_MOST),
                )
                setMeasuredDimension(
                    resolveSize(maxOf(accounts.measuredWidth, menuFrame.measuredWidth), widthMeasureSpec),
                    paddingTop + paddingBottom + accounts.measuredHeight + menuFrame.measuredHeight,
                )
            }
        }
        column.orientation = LinearLayout.VERTICAL
        column.addView(menuFrame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        if (accountsAtBottom) {
            column.addView(accounts, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        drawerColumn = column

        val container = FrameLayout(context)
        sideMenuContainer = container
        val card = if (floating) FrameLayout(context) else null
        drawerCard = card
        if (card != null) {
            card.clipToOutline = true
            card.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            container.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
            container.setOnClickListener { drawerLayoutContainer.inu_drawer?.closeDrawer(false) }
        } else {
            container.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        applyDrawerBackground()
        if (!accountsAtBottom) {
            val buttonSize = dp(DrawerThemeButton.SIZE_DP.toFloat())
            val button = DrawerThemeButton(context, drawerLayoutContainer)
            themeButton = button
            container.addView(button, FrameLayout.LayoutParams(buttonSize, buttonSize, Gravity.LEFT or Gravity.BOTTOM))
        }
        applyInsets()
        container.setOnApplyWindowInsetsListener { _, insets ->
            applyInsets()
            insets
        }

        val width = minOf(
            dp(320f),
            minOf(AndroidUtilities.displaySize.x, AndroidUtilities.displaySize.y) - dp(56f)
        )

        val lp = FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.MATCH_PARENT)
        val controller = DrawerSwipeController(drawerLayoutContainer)
        drawerLayoutContainer.inu_drawer = controller
        controller.setDrawerLayout(container, column, lp, floating)
        controller.setAllowOpenDrawer(true, false)

        installThemeObserver()
        installProxyObserver()
        installUpdateLayout(context as? Activity, card ?: container)
    }

    private val isFloating: Boolean
        get() = InuConfig.DRAWER_BOTTOM_ACCOUNTS.value && InuConfig.DRAWER_ITEMS_AT_BOTTOM.value && InuConfig.DRAWER_FLOATING.value

    private fun applyDrawerBackground() {
        val color = Theme.getColor(Theme.key_chats_menuBackground)
        val card = drawerCard
        if (card == null) {
            sideMenuContainer?.setBackgroundColor(color)
        } else {
            sideMenuContainer?.background = null
            card.background = Theme.createRoundRectDrawable(dp(FLOATING_CORNER_RADIUS_DP), color)
        }
    }

    private fun installUpdateLayout(
        activity: Activity?,
        parent: FrameLayout,
    ) {
        if (activity == null) return
        // Stock UpdateLayoutWrapper: paints accent across the navbar inset, propagates
        // paddingBottom to the row so centered content stays in the visible 44dp.
        val wrapper = UpdateLayoutWrapper(activity)
        parent.addView(
            wrapper,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            ),
        )
        if (drawerCard == null) {
            // UpdateLayoutWrapper.setPadding propagates to children — but only children that exist
            // at call time. The row is added later by UpdateLayout.createUpdateUI, so always
            // re-propagate on every inset dispatch instead of guarding by current value.
            wrapper.setOnApplyWindowInsetsListener { v, insets ->
                v.setPadding(0, 0, 0, insets.systemWindowInsetBottom)
                v.requestLayout()
                insets
            }
            wrapper.setPadding(0, 0, 0, AndroidUtilities.navigationBarHeight)
        }

        // Overwrites any prior UpdateLayout, releasing its Activity ref (Activity.recreate path).
        val ul = ApplicationLoader.applicationLoaderInstance
            ?.takeUpdateLayout(activity, wrapper) ?: return
        updateLayout = ul
        applyInsets()
        ul.updateAppUpdateViews(UserConfig.selectedAccount, false)

        // Observer lambda closes only over singleton state — registered once per process.
        if (updateObserver == null) {
            val obs = NotificationCenter.NotificationCenterDelegate { id, _, args ->
                val current = updateLayout ?: return@NotificationCenterDelegate
                when (id) {
                    NotificationCenter.appUpdateAvailable -> {
                        val animated = args.getOrNull(0) as? Boolean ?: true
                        current.updateAppUpdateViews(UserConfig.selectedAccount, animated)
                        applyInsets()
                        refreshMenuButton(animated)
                    }

                    NotificationCenter.appUpdateLoading -> {
                        current.updateFileProgress(null)
                        current.updateAppUpdateViews(UserConfig.selectedAccount, true)
                        refreshMenuButton(true)
                    }

                    NotificationCenter.fileLoadProgressChanged -> {
                        current.updateFileProgress(args)
                        refreshMenuButton(true)
                    }

                    NotificationCenter.fileLoaded, NotificationCenter.fileLoadFailed -> {
                        val name = args.getOrNull(0) as? String ?: return@NotificationCenterDelegate
                        val doc = SharedConfig.pendingAppUpdate?.document ?: return@NotificationCenterDelegate
                        if (name == FileLoader.getAttachFileName(doc)) {
                            current.updateAppUpdateViews(UserConfig.selectedAccount, true)
                            refreshMenuButton(true)
                        }
                    }
                }
            }
            updateObserver = obs
            val global = NotificationCenter.getGlobalInstance()
            global.addObserver(obs, NotificationCenter.appUpdateAvailable)
            global.addObserver(obs, NotificationCenter.appUpdateLoading)
            for (account in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
                val nc = NotificationCenter.getInstance(account)
                nc.addObserver(obs, NotificationCenter.fileLoadProgressChanged)
                nc.addObserver(obs, NotificationCenter.fileLoaded)
                nc.addObserver(obs, NotificationCenter.fileLoadFailed)
            }
        }
        refreshMenuButton(false)
    }

    /** Drawer-mode menu button that shows the pending update state. Mirrors stock Telegram 11.4.2's `updateMenuButton`. */
    @JvmStatic
    fun createMenuDrawable(): MenuDrawable {
        val drawable = MenuDrawable()
        drawable.setRoundCap()
        menuDrawables.add(drawable)
        refreshMenuButton(drawable, false)
        return drawable
    }

    private fun refreshMenuButton(animated: Boolean) {
        for (drawable in menuDrawables.toList()) refreshMenuButton(drawable, animated)
    }

    private fun refreshMenuButton(d: MenuDrawable, animated: Boolean) {
        val type: Int
        val downloadProgress: Float
        if (SharedConfig.isAppUpdateAvailable()) {
            val doc = SharedConfig.pendingAppUpdate.document
            val fileName = FileLoader.getAttachFileName(doc)
            if (UpdateHelper.isPendingStart || FileLoader.getInstance(UpdateHelper.downloadAccount).isLoadingFile(fileName)) {
                type = MenuDrawable.TYPE_UDPATE_DOWNLOADING
                downloadProgress = ImageLoader.getInstance().getFileProgress(fileName) ?: 0f
            } else {
                type = MenuDrawable.TYPE_UDPATE_AVAILABLE
                downloadProgress = 0f
            }
        } else {
            type = MenuDrawable.TYPE_DEFAULT
            downloadProgress = 0f
        }
        d.setType(type, animated)
        d.setUpdateDownloadProgress(downloadProgress, animated)
    }

    private fun updateBottomFade() {
        val list = sideMenu ?: return
        fadeView?.setFadeZoneBottom(if (list.canScrollVertically(1)) dp(BOTTOM_ACCOUNTS_FADE_DP) else 0)
    }

    private fun applyInsets() {
        val updateBanner = if (SharedConfig.isAppUpdateAvailable()) dp(UPDATE_BANNER_HEIGHT_DP) else 0
        val statusBar = AndroidUtilities.statusBarHeight
        if (drawerCard != null) {
            val gap = dp(FLOATING_GAP_DP)
            val topPadding = dp(FLOATING_TOP_PADDING_DP)
            val bottomFade = dp(BOTTOM_ACCOUNTS_FADE_DP)
            sideMenuContainer?.setPadding(gap, statusBar + gap, 0, AndroidUtilities.navigationBarHeight + gap)
            sideMenu?.let { it.setPadding(it.paddingLeft, topPadding, it.paddingRight, 0) }
            fadeView?.setFadeHeightTop(topPadding)
            fadeView?.setFadeZoneTop(topPadding)
            fadeView?.setFadeHeightBottom(bottomFade)
            updateBottomFade()
            drawerColumn?.setPadding(0, 0, 0, dp(FLOATING_BOTTOM_PADDING_DP) + updateBanner)
            return
        }
        val bottomInset = AndroidUtilities.navigationBarHeight + updateBanner
        val accountsAtBottom = InuConfig.DRAWER_BOTTOM_ACCOUNTS.value
        fadeView?.setFadeZoneTop(statusBar)
        val buttonMargin = dp(THEME_BUTTON_MARGIN_DP)
        themeButton?.let { button ->
            val lp = button.layoutParams as FrameLayout.LayoutParams
            lp.leftMargin = buttonMargin
            lp.bottomMargin = bottomInset + buttonMargin
            button.layoutParams = lp
        }
        val bottomFade = if (accountsAtBottom) dp(BOTTOM_ACCOUNTS_FADE_DP) else bottomInset + dp(DrawerThemeButton.SIZE_DP.toFloat()) + buttonMargin * 2
        fadeView?.inu_setFadeHeightBottom(bottomFade, !accountsAtBottom)
        if (accountsAtBottom) updateBottomFade() else fadeView?.setFadeZoneBottom(bottomFade)
        sideMenu?.let {
            it.setPadding(it.paddingLeft, if (accountsAtBottom) statusBar + dp(8f) else statusBar, it.paddingRight, if (accountsAtBottom) 0 else bottomFade)
        }
        drawerColumn?.setPadding(0, 0, 0, if (accountsAtBottom) bottomInset else 0)
    }

    /** Tint for drawer surfaces that sit on the menu background (current account, theme button). */
    @JvmStatic
    fun getTonalColor(): Int = ColorUtils.blendARGB(
        Theme.getColor(Theme.key_chats_menuBackground),
        Theme.getColor(Theme.key_chats_menuItemText),
        0.08f,
    )

    private fun applySideMenuColors(sm: RecyclerListView) {
        val bg = Theme.getColor(Theme.key_chats_menuBackground)
        sm.setBackgroundColor(bg)
        sm.setGlowColor(bg)
        sm.setSelectorDrawableColor(Theme.getColor(Theme.key_listSelector))
    }

    private fun installThemeObserver() {
        if (themeObserver != null) return
        val obs = NotificationCenter.NotificationCenterDelegate { id, _, _ ->
            if (id == NotificationCenter.didSetNewTheme || id == NotificationCenter.reloadInterface) {
                refreshTheme()
            }
        }
        themeObserver = obs
        NotificationCenter.getGlobalInstance().addObserver(obs, NotificationCenter.didSetNewTheme)
        NotificationCenter.getGlobalInstance().addObserver(obs, NotificationCenter.reloadInterface)
    }

    private fun installProxyObserver() {
        if (proxyObserver != null) return
        val obs = NotificationCenter.NotificationCenterDelegate { id, _, _ ->
            if (id == NotificationCenter.proxySettingsChanged) {
                adapter?.notifyDataSetChanged()
            }
        }
        proxyObserver = obs
        NotificationCenter.getGlobalInstance().addObserver(obs, NotificationCenter.proxySettingsChanged)
    }

    fun toggleNightMode(source: View, drawerLayoutContainer: DrawerLayoutContainer, themeButton: DrawerThemeButton? = null) {
        if (DialogsActivity.switchingTheme) {
            adapter?.notifyDataSetChanged()
            return
        }
        DialogsActivity.switchingTheme = true
        val preferences = ApplicationLoader.applicationContext.getSharedPreferences("themeconfig", Activity.MODE_PRIVATE)
        var dayThemeName = preferences.getString("lastDayTheme", "Blue")!!
        if (Theme.getTheme(dayThemeName)?.isDark != false) dayThemeName = "Blue"
        var nightThemeName = preferences.getString("lastDarkTheme", "Dark Blue")!!
        if (Theme.getTheme(nightThemeName)?.isDark != true) nightThemeName = "Dark Blue"
        val activeTheme = Theme.getActiveTheme()
        if (dayThemeName == nightThemeName) {
            if (activeTheme.isDark || dayThemeName == "Dark Blue" || dayThemeName == "Night") {
                dayThemeName = "Blue"
            } else {
                nightThemeName = "Dark Blue"
            }
        }
        val toDark = dayThemeName == activeTheme.key
        val target = Theme.getTheme(if (toDark) nightThemeName else dayThemeName)
        val post = {
            val pos = IntArray(2)
            source.getLocationInWindow(pos)
            pos[0] += source.measuredWidth / 2
            pos[1] += source.measuredHeight / 2
            NotificationCenter.getGlobalInstance().postNotificationName(
                NotificationCenter.needSetDayNightTheme, target, false, pos, -1, toDark, themeButton,
            )
        }
        if (themeButton != null) themeButton.playSwitch(toDark, post) else post()
        val nav = drawerLayoutContainer.parentActionBarLayout
        Theme.turnOffAutoNight(nav?.lastFragment?.let { BulletinFactory.of(it) }) {
            drawerLayoutContainer.inu_drawer?.closeDrawer(false)
            nav.presentFragment(ThemeActivity(ThemeActivity.THEME_TYPE_NIGHT))
        }
    }

    private fun applyProxyEnabled(enabled: Boolean) {
        val proxy = if (enabled) SharedConfig.currentProxy else null
        MessagesController.getGlobalMainSettings().edit()
            .putBoolean("proxy_enabled", enabled && proxy != null)
            .apply()
        if (proxy != null) {
            ConnectionsManager.setProxySettings(true, proxy.settings)
        } else {
            ConnectionsManager.setProxySettings(false, null)
        }
        NotificationCenter.getGlobalInstance()
            .postNotificationName(NotificationCenter.proxySettingsChanged)
    }

    private fun refreshTheme() {
        applyDrawerBackground()
        sideMenu?.let { applySideMenuColors(it) }
        adapter?.notifyDataSetChanged()
        accountsView?.refresh()
        // Static sunDrawable persists across theme changes; re-sync the day/night frame.
        themeButton?.updateSunDrawable(Theme.isCurrentThemeDark())
        themeButton?.updateColors()
        fadeView?.updateColors()
    }

    fun dismissStatusPopup() {
        statusPopup?.dismiss()
        statusPopup = null
    }

    /**
     * Emoji status selector anchored to the drawer profile cell. Ported from
     * 11.14.1 stock LaunchActivity.showSelectStatusDialog, selection handling
     * mirrors 12.x DialogsActivity.showSelectStatusDialog (gift statuses).
     */
    fun showSelectStatusDialog(cell: DrawerProfileCell, drawerLayoutContainer: DrawerLayoutContainer) {
        if (statusPopup != null || SharedConfig.appLocked) return
        val fragment = drawerLayoutContainer.parentActionBarLayout?.lastFragment ?: return
        val account = UserConfig.selectedAccount
        val user = UserConfig.getInstance(account).getCurrentUser() ?: return
        val scrimDrawable = cell.status
        scrimDrawable.play()
        cell.getEmojiStatusLocation(AndroidUtilities.rectTmp2)
        val upwards = InuConfig.DRAWER_BOTTOM_ACCOUNTS.value
        val yoff = if (upwards) {
            // SelectAnimatedEmojiDialog's own max height
            val popupHeight = minOf(dp(410f - 16 - 64), (AndroidUtilities.displaySize.y * .75f).toInt())
            // the dialog draws its emoji copy topPaddingDp / 2 above its bottom edge
            AndroidUtilities.rectTmp2.centerY() + dp(12f) - popupHeight - cell.height
        } else {
            -(cell.height - AndroidUtilities.rectTmp2.centerY()) - dp(16f)
        }
        var xoff = AndroidUtilities.rectTmp2.centerX()
        (cell.context as? Activity)?.window?.decorView?.rootWindowInsets?.let {
            xoff -= it.stableInsetLeft
        }
        val popupLayout = object : SelectAnimatedEmojiDialog(
            fragment,
            cell.context,
            true,
            xoff,
            if (upwards) SelectAnimatedEmojiDialog.TYPE_EMOJI_STATUS_TOP else SelectAnimatedEmojiDialog.TYPE_EMOJI_STATUS,
            true,
            null,
            if (upwards) 24 else 16,
        ) {
            override fun onSettings() {
                drawerLayoutContainer.inu_drawer?.closeDrawer(false)
            }

            override fun willApplyEmoji(
                view: View?,
                documentId: Long?,
                document: TLRPC.Document?,
                gift: TL_stars.TL_starGiftUnique?,
                until: Int?,
            ): Boolean {
                if (gift != null) {
                    val savedStarGift = StarsController.getInstance(account).findUserStarGift(gift.id)
                    return savedStarGift == null || MessagesController.getGlobalMainSettings().getInt("statusgiftpage", 0) >= 2
                }
                return true
            }

            override fun onEmojiSelected(
                emojiView: View?,
                documentId: Long?,
                document: TLRPC.Document?,
                gift: TL_stars.TL_starGiftUnique?,
                until: Int?,
            ) {
                val emojiStatus: TLRPC.EmojiStatus
                if (documentId == null) {
                    emojiStatus = TLRPC.TL_emojiStatusEmpty()
                } else if (gift != null) {
                    val savedStarGift = StarsController.getInstance(account).findUserStarGift(gift.id)
                    if (savedStarGift != null && MessagesController.getGlobalMainSettings().getInt("statusgiftpage", 0) < 2) {
                        MessagesController.getGlobalMainSettings().edit()
                            .putInt("statusgiftpage", MessagesController.getGlobalMainSettings().getInt("statusgiftpage", 0) + 1)
                            .apply()
                        StarGiftSheet(cell.context, account, UserConfig.getInstance(account).getClientUserId(), null)
                            .set(savedStarGift, null)
                            .setupWearPage()
                            .show()
                        dismissStatusPopup()
                        return
                    }
                    val status = TLRPC.TL_inputEmojiStatusCollectible()
                    status.collectible_id = gift.id
                    if (until != null) {
                        status.flags = status.flags or 1
                        status.until = until
                    }
                    emojiStatus = status
                } else {
                    val status = TLRPC.TL_emojiStatus()
                    status.document_id = documentId
                    if (until != null) {
                        status.flags = status.flags or 1
                        status.until = until
                    }
                    emojiStatus = status
                }
                MessagesController.getInstance(account).updateEmojiStatus(emojiStatus, gift)
                dismissStatusPopup()
            }
        }
        if (DialogObject.getEmojiStatusUntil(user.emoji_status) > 0) {
            popupLayout.setExpireDateHint(DialogObject.getEmojiStatusUntil(user.emoji_status))
        }
        val giftId = (user.emoji_status as? TLRPC.TL_emojiStatusCollectible)?.collectible_id
        popupLayout.setSelected(giftId ?: (scrimDrawable.drawable as? AnimatedEmojiDrawable)?.documentId)
        popupLayout.setSaveState(2)
        popupLayout.setScrimDrawable(scrimDrawable, cell.getEmojiStatusDrawableParent())
        val popup = object : SelectAnimatedEmojiDialog.SelectAnimatedEmojiDialogWindow(
            popupLayout,
            LayoutHelper.WRAP_CONTENT,
            LayoutHelper.WRAP_CONTENT,
        ) {
            override fun dismiss() {
                super.dismiss()
                statusPopup = null
            }
        }
        statusPopup = popup
        popup.showAsDropDown(cell, 0, yoff, Gravity.TOP)
        popup.dimBehind()
    }

    @JvmStatic
    fun handleItemClick(
        position: Int,
        view: View,
        drawerLayoutContainer: DrawerLayoutContainer,
        nav: INavigationLayout,
        adapter: DrawerLayoutAdapter,
    ) {
        val account = UserConfig.selectedAccount
        val close = { drawerLayoutContainer.inu_drawer?.closeDrawer(false) }

        // Side-menu attach bot.
        adapter.getAttachMenuBot(position)?.let { bot ->
            val activity = LaunchActivity.instance ?: return
            LaunchActivity.showAttachMenuBot(activity, account, bot, null, true)
            close()
            return
        }

        val itemId = adapter.getId(position)
        // RecyclerListView reports clicks on rows its adapter marks disabled too (header, dividers)
        if (itemId == -1) return
        // #if PLUGINS
        if (itemId >= PluginActions.OPTION_BASE) {
            PluginActions.rowAt(globalActionRows, itemId)?.let {
                PluginActions.dispatch(it, ActionSurface.global(account))
            }
            close()
            return
        }
        // #endif

        when (itemId) {
            ITEM_MY_PROFILE -> {
                openMyProfile(drawerLayoutContainer)
            }

            ITEM_NEW_GROUP -> {
                // mirrors the "New Group" row in ContactsActivity
                if (MessagesController.getInstance(account).isFrozen) {
                    AccountFrozenAlert.show(account)
                } else {
                    nav.presentFragment(GroupCreateActivity(Bundle()))
                    close()
                }
            }

            ITEM_NEW_CHANNEL -> {
                // mirrors the "New Channel" row in ContactsActivity
                if (MessagesController.getInstance(account).isFrozen) {
                    AccountFrozenAlert.show(account)
                } else {
                    val preferences = MessagesController.getGlobalMainSettings()
                    nav.presentFragment(ChannelCreateActivity(Bundle().apply { putInt("step", 0) }))
                    close()
                }
            }

            ITEM_NEW_MESSAGE -> {
                // swapped in for New Group when the FAB has no New Message action
                val top = nav.lastFragment
                val dialogs = if (top is MainTabsActivity) top.currentVisibleFragment else top
                (dialogs as? DialogsActivity)?.openWriteContacts()
                close()
            }

            ITEM_CONTACTS -> {
                val args = Bundle()
                args.putBoolean("needPhonebook", true)
                nav.presentFragment(ContactsActivity(args))
                close()
            }

            ITEM_CALLS -> {
                nav.presentFragment(CallLogActivity())
                close()
            }

            ITEM_SAVED_MESSAGES -> {
                // ChatActivity expects user_id, not dialog_id
                val args = Bundle()
                args.putLong("user_id", UserConfig.getInstance(account).getClientUserId())
                nav.presentFragment(ChatActivity(args))
                close()
            }

            ITEM_NEWS -> {
                nav.presentFragment(NewsActivity().apply { inu_standalone = true })
                close()
            }

            ITEM_ARCHIVE -> {
                val args = Bundle()
                args.putInt("folderId", 1)
                nav.presentFragment(DialogsActivity(args))
                close()
            }

            ITEM_SETTINGS -> {
                nav.presentFragment(SettingsActivity())
                close()
            }

            ITEM_NIGHT_MODE -> (view as? DrawerSwitchCell)?.toggle()

            ITEM_PROXY -> {
                nav.presentFragment(ProxyListActivity())
                close()
            }

            // #if PLUGINS
            ITEM_PLUGINS -> {
                nav.presentFragment(PluginsActivity())
                close()
            }
            // #endif

            else -> close()
        }
    }

    fun openMyProfile(drawerLayoutContainer: DrawerLayoutContainer) {
        val args = Bundle()
        args.putLong("user_id", UserConfig.getInstance(UserConfig.selectedAccount).getClientUserId())
        args.putBoolean("my_profile", true)
        drawerLayoutContainer.parentActionBarLayout.presentFragment(ProfileActivity(args))
        drawerLayoutContainer.inu_drawer?.closeDrawer(false)
    }

    private const val THEME_BUTTON_MARGIN_DP = 16f
    private const val UPDATE_BANNER_HEIGHT_DP = 44f
    private const val FLOATING_GAP_DP = 8f
    private const val FLOATING_CORNER_RADIUS_DP = 28f
    private const val FLOATING_TOP_PADDING_DP = 16f
    // the bottom switcher's divider brings its own top padding, so the list ends flush and only fades over the last row's blank edge
    private const val BOTTOM_ACCOUNTS_FADE_DP = 8f
    // the account switcher's side padding is 12, the card's round corners make an equal gap below look smaller
    private const val FLOATING_BOTTOM_PADDING_DP = 14f
    private const val ITEM_MY_PROFILE = 16
    private const val ITEM_NEW_GROUP = 2
    private const val ITEM_NEW_MESSAGE = 17
    private const val ITEM_CONTACTS = 6
    private const val ITEM_CALLS = 10
    private const val ITEM_SAVED_MESSAGES = 11
    private const val ITEM_SETTINGS = 8
    private const val ITEM_PROXY = DrawerLayoutAdapter.ITEM_PROXY
    private const val ITEM_NIGHT_MODE = DrawerLayoutAdapter.ITEM_NIGHT_MODE
    private const val ITEM_ARCHIVE = DrawerLayoutAdapter.ITEM_ARCHIVE
    private const val ITEM_NEWS = DrawerLayoutAdapter.ITEM_NEWS
    private const val ITEM_PLUGINS = DrawerLayoutAdapter.ITEM_PLUGINS
    private const val ITEM_NEW_CHANNEL = DrawerLayoutAdapter.ITEM_NEW_CHANNEL

    @JvmStatic
    fun notifyDataChanged() {
        adapter?.notifyDataSetChanged()
        accountsView?.refresh()
        // #if PLUGINS
        refreshGlobalActionRows()
        // #endif
    }

    // #if PLUGINS
    private var watchingActions = false

    private fun watchGlobalActions() {
        if (watchingActions) return
        watchingActions = true
        PluginActions.watchCounts { refreshGlobalActionRows() }
    }

    internal var globalActionRows: List<ActionRow> = emptyList()
        private set

    /**
     * a global action's row depends on nothing but the account, so the drawer renders on the same
     * signals it already rebuilds on rather than on being opened, and redraws only when the answer
     * differs from what is on screen. Re-entrancy is bounded by that: the redraw goes straight to
     * the adapter, and the render it does not schedule is what ends the cycle.
     *
     * Registering, unregistering or reloading is the other signal, and the only one that is not the
     * drawer's own: unlike every other menu this one is built once and outlives the gesture, so a
     * row a plugin adds while it is on screen would otherwise wait for an account switch.
     */
    private fun refreshGlobalActionRows() {
        if (globalActionRows.isEmpty() && !PluginActions.hasRows(PluginActions.KIND_GLOBAL)) return
        val surface = ActionSurface.global(UserConfig.selectedAccount)
        PluginActions.render(PluginActions.KIND_GLOBAL, surface) { rows ->
            if (rows == globalActionRows) return@render
            globalActionRows = rows
            adapter?.notifyDataSetChanged()
        }
    }

    // #endif

    /** Old Layout back-button hook: toggles the side drawer. Returns false if unavailable. */
    @JvmStatic
    fun toggleDrawer(parentLayout: INavigationLayout?): Boolean {
        val controller = parentLayout?.drawerLayoutContainer?.inu_drawer ?: return false
        if (controller.isDrawerOpened) controller.closeDrawer(false) else controller.openDrawer(false)
        return true
    }

    @JvmStatic
    fun addDialogsActivityOptions(instance: DialogsActivity, io: ItemOptions, show: Runnable) {
        val bottomTabsHidden = MainTabsHelper.isHidden

        if (bottomTabsHidden) {
            io.add(R.drawable.left_status_profile, getString(R.string.MyProfile)) {
                val args = Bundle()
                args.putLong("user_id", UserConfig.getInstance(instance.currentAccount).getClientUserId())
                args.putBoolean("my_profile", true)
                instance.presentFragment(ProfileActivity(args))
            }
        }

        if (bottomTabsHidden) {
            io.add(R.drawable.msg_settings_old, getString(R.string.Settings)) {
                instance.presentFragment(SettingsActivity())
            }
        }

        // #if PLUGINS
        if (!InuConfig.NAVIGATION_DRAWER.value && PluginActions.hasRows(PluginActions.KIND_GLOBAL)) {
            addGlobalActionOptions(instance, io, show)
            return
        }
        // #endif
        show.run()
    }

    // #if PLUGINS
    /** the drawer holds global actions otherwise; rows are rendered before the show, bounded like the message menu */
    private fun addGlobalActionOptions(instance: DialogsActivity, io: ItemOptions, show: Runnable) {
        val surface = ActionSurface.global(instance.currentAccount)
        var shown = false
        val finish = Runnable {
            if (shown) return@Runnable
            shown = true
            if (!instance.isPaused) show.run()
        }
        PluginActions.render(PluginActions.KIND_GLOBAL, surface) { rows ->
            if (shown) return@render
            AndroidUtilities.cancelRunOnUIThread(finish)
            if (rows.isNotEmpty()) io.addGap()
            for (row in rows) {
                PluginIcons.addMenuItem(io, row.text, row.icon, row.owner, R.drawable.msg_settings_old) {
                    PluginActions.dispatch(row, surface)
                }
                io.last?.let { PluginActions.bindSecondaryCallback(it, row, surface) { io.dismiss() } }
            }
            finish.run()
        }
        AndroidUtilities.runOnUIThread(finish, PluginActions.RENDER_BUDGET_MS)
    }
    // #endif
}
