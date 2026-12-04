package desu.inugram.ui.settings

import android.os.Build
import android.view.View
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.dialogs.DrawerHelper
import desu.inugram.helpers.menu.DrawerMenuConfig
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.TextCheckCell
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class DrawerMenuOrderActivity : MenuOrderActivity<DrawerMenuConfig.Item>() {
    override val config get() = InuConfig.DRAWER_MENU_ITEMS
    override val headerStringRes = R.string.InuDrawerMenuItems
    override val resetStringRes = R.string.InuDrawerMenuReset

    override fun isToggleable(item: DrawerMenuConfig.Item): Boolean = item != DrawerMenuConfig.Item.SETTINGS

    // top-aligned accounts keep the floating theme button instead
    override fun isShown(item: DrawerMenuConfig.Item): Boolean =
        item != DrawerMenuConfig.Item.NIGHT_MODE || InuConfig.DRAWER_BOTTOM_ACCOUNTS.value

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuNavigationDrawer)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        items.add(
            UItem.asRippleCheck(TOGGLE_ENABLED, LocaleController.getString(R.string.Enable))
                .setChecked(InuConfig.NAVIGATION_DRAWER.value)
        )
        items.add(UItem.asShadow(SHADOW_ENABLED, null))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            items.add(
                mkTwoLineCheckItem(
                    TOGGLE_BACK_GESTURE,
                    R.string.InuDrawerBackGesture,
                    R.string.InuDrawerBackGestureInfo,
                    InuConfig.DRAWER_BACK_GESTURE.value,
                )
            )
        }
        items.add(
            UItem.asCheck(TOGGLE_BOTTOM_ACCOUNTS, LocaleController.getString(R.string.InuDrawerBottomAccounts))
                .setChecked(InuConfig.DRAWER_BOTTOM_ACCOUNTS.value)
        )
        if (InuConfig.DRAWER_BOTTOM_ACCOUNTS.value) {
            items.add(
                UItem.asCheck(TOGGLE_ITEMS_AT_BOTTOM, LocaleController.getString(R.string.InuDrawerItemsAtBottom))
                    .setChecked(InuConfig.DRAWER_ITEMS_AT_BOTTOM.value)
            )
            if (InuConfig.DRAWER_ITEMS_AT_BOTTOM.value) {
                items.add(
                    UItem.asCheck(TOGGLE_FLOATING, LocaleController.getString(R.string.InuDrawerFloating))
                        .setChecked(InuConfig.DRAWER_FLOATING.value)
                )
            }
        }
        items.add(UItem.asShadow(SHADOW_LAYOUT, null))
        super.fillItems(items, adapter)
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.id == TOGGLE_ENABLED) {
            val new = !InuConfig.NAVIGATION_DRAWER.value
            (view as? TextCheckCell)?.apply {
                setChecked(new)
                setBackgroundColorAnimated(new, Theme.getColor(if (new) Theme.key_windowBackgroundChecked else Theme.key_windowBackgroundUnchecked))
            }
            val needsRestart = DrawerHelper.setEnabled(parentLayout, new)
            softRebuild()
            if (needsRestart) showRestartBulletin()
            return
        }
        if (item.id == TOGGLE_BACK_GESTURE) {
            (view as? SettingButtonCell)?.isChecked = InuConfig.DRAWER_BACK_GESTURE.toggle()
            if (InuConfig.NAVIGATION_DRAWER.value) showRestartBulletin()
            return
        }
        val config = when (item.id) {
            TOGGLE_BOTTOM_ACCOUNTS -> InuConfig.DRAWER_BOTTOM_ACCOUNTS
            TOGGLE_FLOATING -> InuConfig.DRAWER_FLOATING
            TOGGLE_ITEMS_AT_BOTTOM -> InuConfig.DRAWER_ITEMS_AT_BOTTOM
            else -> return super.onClick(item, view, position, x, y)
        }
        (view as? TextCheckCell)?.isChecked = config.toggle()
        listView.adapter.update(true)
        DrawerHelper.teardown(parentLayout)
        DrawerHelper.ensureSetup(parentLayout)
    }

    companion object {
        private val TOGGLE_ENABLED = InuUtils.generateId()
        private val SHADOW_ENABLED = InuUtils.generateId()
        private val TOGGLE_BACK_GESTURE = InuUtils.generateId()
        private val TOGGLE_BOTTOM_ACCOUNTS = InuUtils.generateId()
        private val TOGGLE_FLOATING = InuUtils.generateId()
        private val TOGGLE_ITEMS_AT_BOTTOM = InuUtils.generateId()
        private val SHADOW_LAYOUT = InuUtils.generateId()

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "drawer",
            titleRes = R.string.InuNavigationDrawer,
            iconRes = R.drawable.msg_settings_old,
            factory = ::DrawerMenuOrderActivity,
            entries = listOf(
                SearchRegistry.Entry("drawer-back-gesture", R.string.InuDrawerBackGesture, TOGGLE_BACK_GESTURE),
                SearchRegistry.Entry("drawer-bottom-accounts", R.string.InuDrawerBottomAccounts, TOGGLE_BOTTOM_ACCOUNTS),
                SearchRegistry.Entry("drawer-items-at-bottom", R.string.InuDrawerItemsAtBottom, TOGGLE_ITEMS_AT_BOTTOM),
                SearchRegistry.Entry("drawer-floating", R.string.InuDrawerFloating, TOGGLE_FLOATING),
            ),
        )
    }
}
