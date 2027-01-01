package desu.inugram.ui.drawer

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import desu.inugram.InuConfig
import desu.inugram.helpers.dialogs.DialogsFabHelper
import desu.inugram.helpers.dialogs.DrawerHelper
import desu.inugram.helpers.dialogs.PullActionHelper
import desu.inugram.helpers.menu.DrawerMenuConfig
// #if PLUGINS
import desu.inugram.helpers.plugins.ui.PluginActions
// #endif
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaDataController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.tlgen.TLGen_AttachMenuBot_attachMenuBot
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.DividerCell
import org.telegram.ui.Components.RecyclerListView

class DrawerLayoutAdapter(
    private val mContext: Context,
    private val header: View?,
    private val onSwitchToggled: (itemId: Int, switchView: View, checked: Boolean) -> Unit,
) : RecyclerListView.SelectionAdapter() {

    private val items = ArrayList<Item?>(11)

    init {
        Theme.createCommonDialogResources(mContext)
        resetItems()
    }

    private val headerCount get() = if (header != null) 1 else 0

    override fun getItemCount(): Int = items.size + headerCount

    override fun notifyDataSetChanged() {
        resetItems()
        super.notifyDataSetChanged()
    }

    override fun isEnabled(holder: RecyclerView.ViewHolder): Boolean {
        val t = holder.itemViewType
        return t == 3 || t == 7
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val view: View = when (viewType) {
            TYPE_HEADER -> header!!
            3 -> DrawerActionCell(mContext)
            7 -> DrawerSwitchCell(mContext)
            else -> DividerCell(mContext) { Theme.getColor(if (it == Theme.key_divider) Theme.key_dialogGrayLine else it) }.apply { setPadding(AndroidUtilities.dp(16f), AndroidUtilities.dp(8f), AndroidUtilities.dp(16f), AndroidUtilities.dp(8f)) }
        }
        view.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        return RecyclerListView.Holder(view)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder.itemViewType) {
            3 -> {
                val cell = holder.itemView as DrawerActionCell
                val item = items[position - headerCount]!!
                item.bind(cell)
                // #if PLUGINS
                val row = PluginActions.rowAt(DrawerHelper.globalActionRows, item.id)
                cell.setPluginIcon(row?.icon, row?.owner)
                // #endif
                cell.setPadding(0, 0, 0, 0)
            }

            7 -> {
                val cell = holder.itemView as DrawerSwitchCell
                val item = items[position - headerCount]!!
                cell.bind(item.text ?: "", item.icon)
                if (item.id == ITEM_PROXY) {
                    cell.setSwitchVisible(SharedConfig.proxyList.isNotEmpty())
                    cell.setChecked(SharedConfig.isProxyEnabled())
                } else {
                    cell.setSwitchVisible(true)
                    cell.setChecked(Theme.isCurrentThemeDark())
                }
                cell.onSwitchToggled = { switchView, checked -> onSwitchToggled(item.id, switchView, checked) }
            }
        }
    }

    override fun getItemViewType(i: Int): Int {
        if (i < headerCount) return TYPE_HEADER
        val id = items.getOrNull(i - headerCount)?.id ?: return 2
        if (id == ITEM_PROXY || id == ITEM_NIGHT_MODE) return 7
        return 3
    }

    fun getId(position: Int): Int = items.getOrNull(position - headerCount)?.id ?: -1

    fun getAttachMenuBot(position: Int): TLGen_AttachMenuBot_attachMenuBot? = items.getOrNull(position - headerCount)?.bot

    private fun resetItems() {
        items.clear()
        if (!UserConfig.getInstance(UserConfig.selectedAccount).isClientActivated()) return

        for (entry in InuConfig.DRAWER_MENU_ITEMS.value) {
            if (!entry.enabled) continue
            when (entry.item) {
                DrawerMenuConfig.Item.MY_PROFILE ->
                    items.add(Item(16, LocaleController.getString(R.string.MyProfile), R.drawable.left_status_profile))

                DrawerMenuConfig.Item.MINI_APPS -> {
                    val menuBots = MediaDataController.getInstance(UserConfig.selectedAccount).getAttachMenuBots()
                    if (menuBots?.bots != null) {
                        for (bot in menuBots.bots) {
                            if (bot is TLGen_AttachMenuBot_attachMenuBot && bot.show_in_side_menu) items.add(Item(bot))
                        }
                    }
                }

                DrawerMenuConfig.Item.DIVIDER -> addDivider()

                // Mirrors the overflow menu: "New Message" replaces "New Group" when the FAB lacks it.
                DrawerMenuConfig.Item.NEW_GROUP ->
                    items.add(Item(if (!DialogsFabHelper.hasNewMessage()) 17 else 2, LocaleController.getString(entry.item.labelRes), entry.item.iconRes))

                DrawerMenuConfig.Item.NEW_CHANNEL ->
                    items.add(Item(ITEM_NEW_CHANNEL, LocaleController.getString(R.string.NewChannel), R.drawable.msg_channel))

                DrawerMenuConfig.Item.CONTACTS ->
                    items.add(Item(6, LocaleController.getString(R.string.Contacts), R.drawable.msg_contacts))

                DrawerMenuConfig.Item.CALLS ->
                    items.add(Item(10, LocaleController.getString(R.string.Calls), R.drawable.msg_calls))

                DrawerMenuConfig.Item.SAVED_MESSAGES ->
                    items.add(Item(11, LocaleController.getString(R.string.SavedMessages), R.drawable.msg_saved))

                DrawerMenuConfig.Item.NEWS -> if (MessagesController.getInstance(UserConfig.selectedAccount).newsFeedAllowed()) {
                    items.add(Item(ITEM_NEWS, LocaleController.getString(R.string.NewsTitle), entry.item.iconRes))
                }

                DrawerMenuConfig.Item.ARCHIVE -> if (PullActionHelper.shouldShowArchiveEntry(UserConfig.selectedAccount)) {
                    items.add(Item(ITEM_ARCHIVE, LocaleController.getString(R.string.ArchivedChats), R.drawable.msg_archive))
                }

                DrawerMenuConfig.Item.PROXY ->
                    items.add(Item(ITEM_PROXY, LocaleController.getString(R.string.ProxySettings), R.drawable.outline_shield_check))

                // top-aligned accounts keep the floating theme button instead
                DrawerMenuConfig.Item.NIGHT_MODE -> if (InuConfig.DRAWER_BOTTOM_ACCOUNTS.value)
                    items.add(Item(ITEM_NIGHT_MODE, LocaleController.getString(R.string.InuDrawerMenuNightMode), R.drawable.menu_night_mode_24))

                DrawerMenuConfig.Item.SETTINGS ->
                    items.add(Item(8, LocaleController.getString(R.string.Settings), R.drawable.msg_settings_old))

                // #if PLUGINS
                DrawerMenuConfig.Item.PLUGINS ->
                    items.add(Item(ITEM_PLUGINS, LocaleController.getString(R.string.InuPlugins), R.drawable.inu_tabler_code))
                // #endif
            }
        }
        if (items.isNotEmpty() && items.last() == null) items.removeAt(items.lastIndex)

        // #if PLUGINS
        val pluginRows = DrawerHelper.globalActionRows
        if (pluginRows.isNotEmpty()) {
            addDivider()
            for (row in pluginRows) {
                items.add(Item(PluginActions.optionIdFor(row.key), row.text, R.drawable.msg_settings_old))
            }
        }
        // #endif
    }

    private fun addDivider() {
        if (items.isNotEmpty() && items.last() != null) items.add(null)
    }

    companion object {
        private const val TYPE_HEADER = 0
        const val ITEM_PROXY = 9
        const val ITEM_ARCHIVE = 18
        const val ITEM_PLUGINS = 19
        const val ITEM_NEW_CHANNEL = 20
        const val ITEM_NIGHT_MODE = 21
        const val ITEM_NEWS = 22
    }

    class Item private constructor(
        val id: Int,
        val text: CharSequence?,
        val icon: Int,
        val bot: TLGen_AttachMenuBot_attachMenuBot?,
    ) {
        constructor(id: Int, text: CharSequence, icon: Int) : this(id, text, icon, null)
        constructor(bot: TLGen_AttachMenuBot_attachMenuBot) : this((100 + (bot.bot_id shr 16)).toInt(), null, 0, bot)

        fun bind(actionCell: DrawerActionCell) {
            if (bot != null) actionCell.setBot(bot)
            else actionCell.setTextAndIcon(id, text!!, icon)
        }
    }
}
