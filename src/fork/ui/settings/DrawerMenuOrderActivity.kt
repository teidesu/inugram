package desu.inugram.ui.settings

import android.view.View
import desu.inugram.InuConfig
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.dialogs.DrawerHelper
import desu.inugram.helpers.menu.DrawerMenuConfig
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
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
            UItem.asCheck(TOGGLE_BOTTOM_ACCOUNTS, LocaleController.getString(R.string.InuDrawerBottomAccounts))
                .setChecked(InuConfig.DRAWER_BOTTOM_ACCOUNTS.value)
        )
        items.add(UItem.asShadow(SHADOW_LAYOUT, null))
        super.fillItems(items, adapter)
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.id != TOGGLE_BOTTOM_ACCOUNTS) return super.onClick(item, view, position, x, y)
        (view as? TextCheckCell)?.isChecked = InuConfig.DRAWER_BOTTOM_ACCOUNTS.toggle()
        listView.adapter.update(true)
        DrawerHelper.teardown(parentLayout)
        DrawerHelper.ensureSetup(parentLayout)
    }

    private companion object {
        val TOGGLE_BOTTOM_ACCOUNTS = InuUtils.generateId()
        val SHADOW_LAYOUT = InuUtils.generateId()
    }
}
