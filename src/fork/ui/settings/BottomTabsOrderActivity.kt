package desu.inugram.ui.settings

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.dialogs.MainTabsHelper
import desu.inugram.helpers.menu.BottomTabsConfig.Item
import desu.inugram.helpers.menu.MenuOrderEntry
import desu.inugram.helpers.theme.M3MainTabsHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.TextCheckCell
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.Components.glass.GlassTabView
import org.telegram.ui.MainTabsLayout

class BottomTabsOrderActivity : MenuOrderActivity<Item>() {
    override val config get() = InuConfig.BOTTOM_TABS_LAYOUT
    override val headerStringRes = R.string.InuDrawerMenuItems
    override val resetStringRes = R.string.InuDrawerMenuReset

    private var preview: BottomTabsPreview? = null

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuBottomTabs)

    override fun getInitialEntries(): MutableList<MenuOrderEntry<Item>> {
        if (config.isCustom) return config.value.toMutableList()
        val stock = MainTabsHelper.getStockTabs(currentAccount)
        return Item.entries.map { MenuOrderEntry(it, it.tabIndex in stock) }.toMutableList()
    }

    override fun isShown(item: Item): Boolean = item != Item.NEWS || messagesController.newsFeedAllowed()

    override fun isToggleable(item: Item): Boolean = item != Item.CHATS

    override fun onRowToggle(entry: MenuOrderEntry<Item>, row: MenuOrderRow?) {
        val isLastSettingsEntry = !InuConfig.NAVIGATION_DRAWER.value && entry.enabled && entry.item in SETTINGS_ENTRIES &&
            entries.none { it.enabled && it.item != entry.item && it.item in SETTINGS_ENTRIES }
        if (isLastSettingsEntry) {
            row?.let { AndroidUtilities.shakeViewSpring(it) }
            return
        }
        super.onRowToggle(entry, row)
    }

    override fun onEntriesChanged() {
        preview?.update()
        softRebuild()
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        items.add(
            UItem.asRippleCheck(TOGGLE_ENABLED, LocaleController.getString(R.string.Enable))
                .setChecked(!InuConfig.BOTTOM_TABS_HIDE.value)
        )
        items.add(UItem.asShadow(SHADOW_ENABLED, null))
        val preview = preview ?: BottomTabsPreview(context, currentAccount).also { preview = it }
        items.add(UItem.asCustom(preview, LayoutHelper.WRAP_CONTENT))
        items.add(UItem.asShadow(SHADOW_PREVIEW, null))
        fillMainSection(items, adapter)
        items.add(UItem.asShadow(SHADOW_OPTIONS, null))
        items.add(UItem.asCheck(TOGGLE_MATERIAL3, LocaleController.getString(R.string.InuMaterial3)).setChecked(InuConfig.M3_BOTTOM_TABS.value))
        items.add(UItem.asCheck(TOGGLE_COMPACT_MODE, LocaleController.getString(R.string.InuCompactMode)).setChecked(InuConfig.BOTTOM_TABS_COMPACT_MODE.value))
        items.add(
            UItem.asCheck(
                TOGGLE_HIDE_ON_SCROLL,
                LocaleController.getString(R.string.InuBottomTabsHideOnScroll),
            ).setChecked(InuConfig.BOTTOM_TABS_HIDE_ON_SCROLL.value)
        )
        fillResetSection(items, adapter)
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            TOGGLE_ENABLED -> {
                val new = !InuConfig.BOTTOM_TABS_HIDE.toggle()
                (view as? TextCheckCell)?.apply {
                    setChecked(new)
                    setBackgroundColorAnimated(new, Theme.getColor(if (new) Theme.key_windowBackgroundChecked else Theme.key_windowBackgroundUnchecked))
                }
                softRebuild()
            }

            TOGGLE_MATERIAL3 -> {
                (view as? TextCheckCell)?.isChecked = InuConfig.M3_BOTTOM_TABS.toggle()
                applyStyle()
            }

            TOGGLE_COMPACT_MODE -> {
                (view as? TextCheckCell)?.isChecked = InuConfig.BOTTOM_TABS_COMPACT_MODE.toggle()
                applyStyle()
            }

            TOGGLE_HIDE_ON_SCROLL -> {
                (view as? TextCheckCell)?.isChecked = InuConfig.BOTTOM_TABS_HIDE_ON_SCROLL.toggle()
                softRebuild()
            }

            else -> super.onClick(item, view, position, x, y)
        }
    }

    private fun applyStyle() {
        preview?.applyStyle()
        softRebuild()
    }

    @SuppressLint("ViewConstructor")
    private class BottomTabsPreview(context: Context, private val account: Int) : FrameLayout(context) {
        private val tabsView = PreviewTabsLayout(context)
        private val tabs = HashMap<Item, GlassTabView>()

        init {
            setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray))
            val padding = dp(PREVIEW_PADDING.toFloat())
            setPadding(padding, padding, padding, padding)
            clipChildren = false
            addView(tabsView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 0, Gravity.CENTER))
            applyStyle()
        }

        fun applyStyle() {
            val margin = dp(MainTabsHelper.mainTabsMargin.toFloat())
            val padding = margin + dp(MainTabsHelper.TAB_PADDING.toFloat())
            tabsView.backgroundInset = margin.toFloat()
            tabsView.backgroundRadius = dp(if (MainTabsHelper.isMaterial) MATERIAL_RADIUS else MainTabsHelper.mainTabsHeight / 2f).toFloat()
            tabsView.inu_materialTabs = false
            tabsView.setPadding(padding, padding, padding, padding)
            M3MainTabsHelper.applyTabsLayout(tabsView)
            tabsView.layoutParams.height = dp(MainTabsHelper.mainTabsHeightWithMargins.toFloat())
            tabsView.removeAllViews()
            tabs.clear()
            for (item in Item.entries) {
                val tab = createTab(item)
                tab.setSelected(item == Item.CHATS, false)
                tabs[item] = tab
                tabsView.addView(tab)
            }
            update(false)
        }

        fun update(animated: Boolean = true) {
            val indexes = MainTabsHelper.getTabs(account)
            if (!MainTabsHelper.isMaterial) tabsView.setMaxWidth(dp(MainTabsHelper.getTabsViewWidth(indexes.size).toFloat()))
            for ((item, tab) in tabs) {
                val position = indexes.indexOf(item.tabIndex)
                tabsView.setPriority(tab, position)
                tabsView.setViewVisible(tab, position >= 0, animated)
            }
            tabsView.requestLayout()
        }

        private fun createTab(item: Item): GlassTabView {
            val animation = when (item) {
                Item.CHATS -> GlassTabView.TabAnimation.CHATS
                Item.NEWS -> GlassTabView.TabAnimation.NEWS
                Item.CONTACTS -> GlassTabView.TabAnimation.CONTACTS
                Item.CALLS -> GlassTabView.TabAnimation.CALLS
                Item.SETTINGS -> GlassTabView.TabAnimation.SETTINGS
                Item.PROFILE -> null
            }
            val tab = if (animation == null) {
                GlassTabView.createAvatar(context, null, account, item.labelRes)
            } else {
                GlassTabView.createMainTab(context, null, animation, item.labelRes)
            }
            tab.isClickable = false
            if (MainTabsHelper.isMaterial) tab.inu_setMaterialTabs()
            tab.setMainTabsCompact(MainTabsHelper.isCompact)
            return tab
        }
    }

    @SuppressLint("ViewConstructor")
    private class PreviewTabsLayout(context: Context) : MainTabsLayout(context, null) {
        private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Theme.getColor(Theme.key_windowBackgroundWhite) }
        private val backgroundRect = RectF()
        var backgroundInset = 0f
        var backgroundRadius = 0f

        init {
            clipChildren = false
            clipToPadding = false
        }

        private val animatedWidth: Float
            get() = if (inu_materialTabs) measuredWidth.toFloat() else metadata.totalWidth + paddingLeft + paddingRight

        override fun onItemsChanged() {
            super.onItemsChanged()
            translationX = (measuredWidth - animatedWidth) / 2f
            invalidate()
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            super.onLayout(changed, l, t, r, b)
            translationX = (measuredWidth - animatedWidth) / 2f
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun dispatchTouchEvent(event: MotionEvent) = false

        override fun dispatchDraw(canvas: Canvas) {
            backgroundRect.set(backgroundInset, backgroundInset, animatedWidth - backgroundInset, height - backgroundInset)
            canvas.drawRoundRect(backgroundRect, backgroundRadius, backgroundRadius, backgroundPaint)
            super.dispatchDraw(canvas)
        }
    }

    companion object {
        private const val PREVIEW_PADDING = 12
        private const val MATERIAL_RADIUS = 12f
        private val SETTINGS_ENTRIES = setOf(Item.SETTINGS, Item.PROFILE)
        private val TOGGLE_ENABLED = InuUtils.generateId()
        private val SHADOW_ENABLED = InuUtils.generateId()
        private val SHADOW_PREVIEW = InuUtils.generateId()
        private val SHADOW_OPTIONS = InuUtils.generateId()
        private val TOGGLE_MATERIAL3 = InuUtils.generateId()
        private val TOGGLE_COMPACT_MODE = InuUtils.generateId()
        private val TOGGLE_HIDE_ON_SCROLL = InuUtils.generateId()

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "bottom-tabs",
            titleRes = R.string.InuBottomTabs,
            iconRes = R.drawable.msg_settings_old,
            factory = ::BottomTabsOrderActivity,
            entries = listOf(
                SearchRegistry.Entry("bottom-tabs-m3", R.string.InuMaterial3, TOGGLE_MATERIAL3),
                SearchRegistry.Entry("bottom-tabs-compact-mode", R.string.InuCompactMode, TOGGLE_COMPACT_MODE),
                SearchRegistry.Entry("bottom-tabs-hide-on-scroll", R.string.InuBottomTabsHideOnScroll, TOGGLE_HIDE_ON_SCROLL),
            ),
        )
    }
}
