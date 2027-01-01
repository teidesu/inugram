package desu.inugram.helpers.chat

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.util.SparseArray
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.content.edit
import desu.inugram.InuConfig
// #if PLUGINS
import desu.inugram.helpers.plugins.ui.ActionKey
import desu.inugram.helpers.plugins.ui.ActionRow
import desu.inugram.helpers.plugins.ui.ActionSurface
import desu.inugram.helpers.plugins.ui.MessageActionSource
import desu.inugram.helpers.plugins.ui.PluginActions
import desu.inugram.helpers.plugins.ui.PluginIcons
// #endif
import desu.inugram.helpers.menu.ChatMenuConfig
import desu.inugram.helpers.menu.reorderByMenu
import desu.inugram.helpers.menu.reorderByKeys
import desu.inugram.helpers.translate.TranslateHelper
import desu.inugram.ui.showInputDialog
import java.util.WeakHashMap
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.BuildVars
import org.telegram.messenger.ChatObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.messenger.Utilities
import org.telegram.tgnet.TLRPC
import org.telegram.tlgen.TLGen_Chat
import org.telegram.tlgen.TLGen_MessageAction_messageActionEmpty
import org.telegram.tlgen.TLGen_channels_ChannelParticipant
import org.telegram.tlgen.TLMethod_channels_getParticipant
import org.telegram.ui.ActionBar.ActionBarMenu
import org.telegram.ui.ActionBar.ActionBarMenuItem
import org.telegram.ui.ActionBar.ActionBarMenuSubItem
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.AvatarPreviewer
import org.telegram.ui.BasePermissionsActivity
import org.telegram.ui.Cells.CheckBoxCell
import org.telegram.ui.ChannelAdminLogActivity
import org.telegram.ui.ChatActivity
import org.telegram.ui.ChatRightsEditActivity
import org.telegram.ui.ChatUsersActivity
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.ChatActivityEnterView
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.SharedMediaLayout
import org.telegram.utils.roundvideo.RoundVideoExport
import org.telegram.ui.Components.TranslateAlert2
import org.telegram.ui.ManageLinksActivity
import org.telegram.ui.MessageSendPreview
import org.telegram.ui.RestrictedLanguagesSelectActivity
import org.telegram.ui.StatisticActivity

/**
 * Owns the customizable chat-header overflow menu, the message-selection action bar
 * (extra buttons + overflow), and the per-dialog pinned-panel hide toggle.
 */
object ChatActionsHelper {
    // header overflow custom actions
    const val ACTION_OPEN_IN_DISCUSSION = 504
    const val ACTION_SHOW_PINNED_PANEL = 506
    const val ACTION_PINNED_UNPIN_ALL = 507
    const val ACTION_RECENT_ACTIONS = 513
    const val ACTION_GO_TO_BEGINNING = 514
    const val ACTION_GO_TO_MESSAGE = 515
    const val ACTION_DELETE_OWN_MESSAGES = 516
    const val ACTION_STATISTICS = 517
    const val ACTION_ADMINISTRATORS = 518
    const val ACTION_PERMISSIONS = 519
    const val ACTION_INVITE_LINKS = 520
    const val ACTION_PLUGIN_ACTIONS = 521
    const val ACTION_SHOW_HIDDEN_MESSAGES = 522
    const val ACTION_ADD_TO_NEWS = 523
    const val ACTION_REMOVE_FROM_NEWS = 524

    // selection action mode
    const val ACTION_SELECT_RANGE = 1500
    const val ACTION_SELECTION_MENU = 1501
    const val ACTION_SEL_SAVE = 1502
    const val ACTION_SEL_TRANSLATE = 1503
    const val ACTION_SEL_GALLERY = 1504
    const val ACTION_SEL_PIN = 1505
    const val ACTION_SEL_UNPIN = 1506
    const val ACTION_SEL_FORWARD_NO_QUOTE = 1507
    const val ACTION_SEL_DOWNLOADS = 1508
    private const val SELECTION_RENDER_DEBOUNCE_MS = 32L

    /** the back row and the gap under it, which every plugin submenu keeps across a rebuild */
    private const val SUBMENU_HEADER_CELLS = 2

    // --- chat header menu ---

    @JvmStatic
    fun reorder(lazyList: ArrayList<ActionBarMenuItem.Item>) {
        val entries = InuConfig.CHAT_MENU_ITEMS.value
        val enabledRows = reorderByMenu(lazyList, entries) { ChatMenuConfig.Item.forId(it.id) }
        // #if PLUGINS
        val pluginKeys = enabledRows.mapNotNull { PluginActions.keyForOption(it.id) }
        val order = PluginActions.mainOrder(
            PluginActions.KIND_CHAT,
            entries.filter { it.enabled }.map { it.item.key },
            pluginKeys,
        )
        val ordered = reorderByKeys(enabledRows, order) { item ->
            ChatMenuConfig.Item.forId(item.id)?.let { PluginActions.builtInOrderKey(it.key) }
                ?: PluginActions.keyForOption(item.id)?.let(PluginActions::pluginOrderKey)
        }
        // #else
        val ordered = enabledRows
        // #endif
        lazyList.clear()
        lazyList.addAll(ordered)
    }

    @JvmStatic
    fun addItems(activity: ChatActivity, headerItem: ActionBarMenuItem) {
        if (activity.currentEncryptedChat == null) {
            headerItem.lazilyAddSubItem(
                ACTION_SHOW_PINNED_PANEL, R.drawable.msg_pin,
                LocaleController.getString(R.string.InuShowPinnedPanel),
            )
            headerItem.setSubItemShown(ACTION_SHOW_PINNED_PANEL, false)
            revealItems[activity] = headerItem.lazilyAddSubItem(
                ACTION_SHOW_HIDDEN_MESSAGES, R.drawable.msg_message,
                LocaleController.getString(R.string.InuShowFilteredMessages),
            )
            updateRevealItem(activity)
        }
        if (InuConfig.CLASSIC_CHANNEL_BOTTOM_BAR.value && activity.inu_canUseNews()) {
            headerItem.lazilyAddSubItem(
                ACTION_ADD_TO_NEWS, R.drawable.inu_news_outline,
                LocaleController.getString(R.string.ChannelAddToNews),
            )
            headerItem.lazilyAddSubItem(
                ACTION_REMOVE_FROM_NEWS, R.drawable.msg_leave,
                LocaleController.getString(R.string.ChannelRemoveFromNews),
            )
            updateNewsItems(activity)
        }
        if (canViewAdminLog(activity.currentChat)) {
            headerItem.lazilyAddSubItem(
                ACTION_RECENT_ACTIONS, R.drawable.msg_log,
                LocaleController.getString(R.string.EventLog),
            )
        }
        headerItem.lazilyAddSubItem(
            ACTION_GO_TO_BEGINNING, R.drawable.msg_go_up,
            LocaleController.getString(R.string.InuJumpToBeginning),
        )
        headerItem.lazilyAddSubItem(
            ACTION_GO_TO_MESSAGE, R.drawable.msg_message,
            LocaleController.getString(R.string.InuGoToMessage),
        )
        if (DeleteOwnMessagesHelper.isApplicable(activity.currentChat)) {
            headerItem.lazilyAddSubItem(
                ACTION_DELETE_OWN_MESSAGES, R.drawable.msg_delete,
                LocaleController.getString(R.string.InuDeleteOwnMessages),
            )
        }
        if (ChatObject.isBoostSupported(activity.currentChat) && ChatObject.hasAdminRights(activity.currentChat)) {
            headerItem.lazilyAddSubItem(
                ACTION_STATISTICS, R.drawable.msg_stats,
                LocaleController.getString(R.string.Statistics),
            )
        }
        val chat = activity.currentChat
        if (chat != null && (!chat.broadcast || ChatObject.hasAdminRights(chat))) {
            headerItem.lazilyAddSubItem(
                ACTION_ADMINISTRATORS, R.drawable.msg_admins,
                LocaleController.getString(R.string.ChannelAdministrators),
            )
            headerItem.lazilyAddSubItem(
                ACTION_PERMISSIONS, R.drawable.msg_permissions,
                LocaleController.getString(R.string.ChannelPermissions),
            )
        }
        if (canViewInviteLinks(activity)) {
            headerItem.lazilyAddSubItem(
                ACTION_INVITE_LINKS, R.drawable.msg_link2,
                LocaleController.getString(R.string.InviteLinks),
            )
        }
        // #if PLUGINS
        addPluginItems(activity, headerItem)
        // #endif
    }

    // #if PLUGINS
    // --- plugin rows (inu.registerChatAction) ---

    // one entry per open chat; the rows a menu drew are what a click on it resolves against
    private class ChatPluginMenu(val headerItem: ActionBarMenuItem, val surface: ActionSurface) {
        var rows = emptyList<ActionRow>()
        val pinnedItems = HashMap<ActionKey, ActionBarMenuItem.Item>()
        var submenu: ItemOptions? = null
        var swipeBackShown = false
        var actionsItem: ActionBarMenuItem.Item? = null
        var generation = 0
    }

    private val pluginMenus = WeakHashMap<ChatActivity, ChatPluginMenu>()
    private var watchingActions = false

    internal class SelectionPluginMenu(
        val source: MessageActionSource,
        val submenu: ItemOptions,
        val actionsCell: ActionBarMenuSubItem,
    ) {
        val cells = HashMap<ActionKey, ActionBarMenuSubItem>()
        var rows = emptyList<ActionRow>()
        var surface: ActionSurface? = null
        var generation = 0
        var pending: Runnable? = null
    }
    // #endif

    private val selectionMenus = WeakHashMap<ChatActivity, SelectionMenu>()
    private val revealItems = WeakHashMap<ChatActivity, ActionBarMenuItem.Item>()

    @JvmStatic
    fun onShowHeaderMenu(activity: ChatActivity) {
        updateRevealItem(activity)
        updateNewsItems(activity)
    }

    fun updateRevealItem(activity: ChatActivity) {
        val item = revealItems[activity] ?: return
        val revealed = BlockedMessagesHelper.isRevealed(activity.currentAccount, activity.dialogId)
        item.setText(LocaleController.getString(if (revealed) R.string.InuHideFilteredMessages else R.string.InuShowFilteredMessages))
        item.setIcon(if (revealed) R.drawable.menu_hide_gift else R.drawable.msg_message)
        activity.headerItem?.setSubItemShown(ACTION_SHOW_HIDDEN_MESSAGES, revealed || BlockedMessagesHelper.hasFiltered(activity.messages))
    }

    private fun updateNewsItems(activity: ChatActivity) {
        val headerItem = activity.headerItem ?: return
        val chat = activity.currentChat ?: return
        val canAdd = !chat.in_news && !ChatObject.canWriteToChat(chat) && !(ChatObject.isNotInChat(chat) && chat.join_request)
        headerItem.setSubItemShown(ACTION_ADD_TO_NEWS, canAdd)
        headerItem.setSubItemShown(ACTION_REMOVE_FROM_NEWS, chat.in_news)
    }

    fun onFragmentDestroy(activity: ChatActivity) {
        if (revealItems.remove(activity) != null) BlockedMessagesHelper.setRevealed(activity.currentAccount, activity.dialogId, false)
        // #if PLUGINS
        pluginMenus.remove(activity)
        val state = selectionMenus.remove(activity)?.plugins ?: return
        state.generation++
        state.pending?.let(AndroidUtilities::cancelRunOnUIThread)
        state.pending = null
        // #else
        selectionMenus.remove(activity)
        // #endif
    }

    // #if PLUGINS
    /**
     * The rows arrive one globalQueue hop later - an engine cannot be entered from the ui thread -
     * which is why they are rendered here, when the chat's menu is *built*, rather than when the
     * user opens it. `lazilyAddSubItem` is what makes that work: the header lays its lazy items out
     * every time the submenu opens, so rows added after this returns still show up.
     */
    private fun addPluginItems(activity: ChatActivity, headerItem: ActionBarMenuItem) {
        pluginMenus.remove(activity)
        if (!InuConfig.PLUGINS_ENABLED.value) return
        val state = ChatPluginMenu(headerItem, pluginSurface(activity))
        pluginMenus[activity] = state
        watchPluginActions()
        if (!PluginActions.hasRows(PluginActions.KIND_CHAT)) return
        refreshPluginItems(activity, state)
    }

    /**
     * this menu is built once and lives as long as the chat, so a plugin that registers, drops or
     * renames a row while it is on screen - a reload, which dev mode does on every push - would
     * otherwise be answered by rows drawn for an engine that is gone.
     */
    private fun watchPluginActions() {
        if (watchingActions) return
        watchingActions = true
        PluginActions.watchCounts {
            for ((activity, state) in pluginMenus.entries.toList()) {
                if (activity.isFinished) continue
                refreshPluginItems(activity, state)
            }
        }
    }

    private fun refreshPluginItems(activity: ChatActivity, state: ChatPluginMenu) {
        val headerItem = state.headerItem
        // a render with no dynamic rows answers without leaving the ui thread, so two refreshes can
        // land out of order
        state.generation++
        val generation = state.generation
        PluginActions.render(PluginActions.KIND_CHAT, state.surface) { rows ->
            if (activity.isFinished || pluginMenus[activity] !== state) return@render
            if (state.generation != generation) return@render
            state.rows = rows
            val enabled = rows.filter { PluginActions.isEnabled(it.key) }
            val pinned = enabled.filter { PluginActions.isShownInline(it.key, enabled) }
            val pinnedKeys = pinned.map { it.key }
            for ((key, item) in state.pinnedItems) {
                if (key in pinnedKeys) continue
                headerItem.hideSubItem(PluginActions.optionIdFor(key))
                item.inu_bindCell(null)
            }
            for (row in pinned) {
                val id = PluginActions.optionIdFor(row.key)
                val item = state.pinnedItems.getOrPut(row.key) {
                    headerItem.lazilyAddSubItem(id, R.drawable.msg_settings_old, row.text)
                }
                headerItem.showSubItem(id)
                item.inu_bindCell { cell ->
                    PluginIcons.setIcon(cell, row.text, row.icon, row.owner, R.drawable.msg_settings_old)
                    PluginActions.bindSecondaryCallback(cell, row, state.surface) { headerItem.closeSubMenu() }
                }
            }
            updatePluginSubmenu(activity, state, PluginActions.getSubmenuRows(PluginActions.KIND_CHAT, enabled))
        }
    }

    /** the back row and the gap under it stay; a plugin row takes its icon's resources with it */
    private fun clearSubmenuRows(submenu: ItemOptions) {
        val layout = submenu.linearLayout
        while (layout.childCount > SUBMENU_HEADER_CELLS) {
            val cell = layout.getChildAt(SUBMENU_HEADER_CELLS)
            if (cell is ActionBarMenuSubItem) PluginIcons.clearIcon(cell.imageView)
            layout.removeViewAt(SUBMENU_HEADER_CELLS)
        }
    }

    private fun updatePluginSubmenu(activity: ChatActivity, state: ChatPluginMenu, rows: List<ActionRow>) {
        val headerItem = state.headerItem
        if (rows.isEmpty()) {
            if (state.swipeBackShown) headerItem.hideSubItem(ACTION_PLUGIN_ACTIONS)
            state.swipeBackShown = false
            // the cells that are left would otherwise hold the engine that drew them until the chat closes
            state.submenu?.let(::clearSubmenuRows)
            return
        }
        val submenu = state.submenu ?: ItemOptions.swipeback(headerItem.popupLayout, activity.resourceProvider).apply {
            add(R.drawable.ic_ab_back, LocaleController.getString(R.string.Back)) {
                headerItem.popupLayout.swipeBack?.closeForeground()
            }
            addGap()
            state.submenu = this
        }
        clearSubmenuRows(submenu)
        addSubmenuRows(submenu, rows, state.surface, headerItem::closeSubMenu)
        if (headerItem.hasSubItem(ACTION_PLUGIN_ACTIONS)) {
            headerItem.showSubItem(ACTION_PLUGIN_ACTIONS)
        } else {
            state.actionsItem = headerItem.inu_lazilyAddSwipeBackItem(
                ACTION_PLUGIN_ACTIONS,
                R.drawable.msg_settings_old,
                null,
                LocaleController.getString(R.string.InuActions),
                submenu.linearLayout,
            )
        }
        state.swipeBackShown = true
    }

    private fun addSubmenuRows(submenu: ItemOptions, rows: List<ActionRow>, surface: ActionSurface, close: () -> Unit) {
        for (row in rows) {
            PluginIcons.addMenuItem(submenu, row.text, row.icon, row.owner, R.drawable.msg_settings_old) {
                PluginActions.dispatch(row, surface)
                close()
            }
            submenu.last?.let { PluginActions.bindSecondaryCallback(it, row, surface, close) }
        }
    }

    /** the sidebar copies the header menu into its own popup, where the header's swipe-back cannot open */
    @JvmStatic
    fun addSidebarPluginActions(activity: ChatActivity, options: ItemOptions, subItem: ActionBarMenuSubItem): Boolean {
        val state = pluginMenus[activity] ?: return false
        val inlineRow = (subItem.tag as? Int)?.let { PluginActions.rowAt(state.rows, it) }
        if (inlineRow != null) {
            addSubmenuRows(options, listOf(inlineRow), state.surface, options::dismiss)
            return true
        }
        if (state.actionsItem?.view !== subItem) return false
        val enabled = state.rows.filter { PluginActions.isEnabled(it.key) }
        val submenu = options.makeSwipeback()
        submenu.add(R.drawable.ic_ab_back, LocaleController.getString(R.string.Back)) { options.closeSwipeback() }
        submenu.addGap()
        addSubmenuRows(submenu, PluginActions.getSubmenuRows(PluginActions.KIND_CHAT, enabled), state.surface, options::dismiss)
        options.add(R.drawable.msg_settings_old, subItem.textView.text) { options.openSwipeback(submenu) }
        options.last?.setRightIcon(R.drawable.msg_arrowright)
        return true
    }

    // #endif

    /** the send-button long-press sheet: its fork rows, and the sheet's own `show()` */
    @JvmStatic
    fun showSendPreview(enterView: ChatActivityEnterView, options: ItemOptions, preview: MessageSendPreview) {
        addRefetchWebPreviewItem(enterView.parentFragment, enterView, options, preview)
        options.setupSelectors()
        preview.show()
    }

    private fun addRefetchWebPreviewItem(
        activity: ChatActivity?,
        enterView: ChatActivityEnterView,
        options: ItemOptions,
        preview: MessageSendPreview,
    ) {
        if (activity == null) return
        val text = enterView.fieldText ?: return
        if (!WebPreviewHelper.hasUrl(text)) return
        options.add(R.drawable.msg_retry, LocaleController.getString(R.string.InuRefetchWebPreview)) {
            preview.dismiss(false)
            enterView.messageSendPreview = null
            activity.inu_refetchWebPreview()
        }
    }

    // #if PLUGINS
    private fun pluginSurface(activity: ChatActivity) = ActionSurface.chat(
        activity.currentAccount,
        activity.dialogId,
        activity.topicId,
    )

    private fun dispatchPluginItem(id: Int, activity: ChatActivity): Boolean {
        if (activity.actionBar?.isActionModeShowed == true) {
            val menu = selectionMenus[activity]
            if (menu != null && dispatchSelectionPluginItem(menu, id)) return true
        }
        val state = pluginMenus[activity] ?: return false
        val row = PluginActions.rowAt(state.rows, id) ?: return false
        PluginActions.dispatch(row, state.surface)
        return true
    }

    // #endif

    @JvmStatic
    fun handleClick(id: Int, activity: ChatActivity): Boolean {
        // #if PLUGINS
        if (id >= PluginActions.OPTION_BASE) return dispatchPluginItem(id, activity)
        // #endif
        when (id) {
            ACTION_SHOW_PINNED_PANEL -> showPinnedPanel(activity)
            ACTION_RECENT_ACTIONS -> {
                val chat = activity.currentChat
                if (chat != null) activity.presentFragment(ChannelAdminLogActivity(chat))
            }

            ACTION_GO_TO_BEGINNING -> ChatHelper.jumpToBeginning(activity)
            ACTION_GO_TO_MESSAGE -> showGoToMessageDialog(activity)
            ACTION_DELETE_OWN_MESSAGES -> DeleteOwnMessagesHelper.start(activity)
            ACTION_STATISTICS -> {
                val chat = activity.currentChat
                if (chat != null) activity.presentFragment(StatisticActivity.create(chat, false))
            }

            ACTION_ADMINISTRATORS -> openChatUsers(activity, ChatUsersActivity.TYPE_ADMIN)
            ACTION_PERMISSIONS -> run {
                val chat = activity.currentChat
                if (chat != null) openChatUsers(
                    activity,
                    if (!ChatObject.isChannelAndNotMegaGroup(chat) && !chat.gigagroup) {
                        ChatUsersActivity.TYPE_KICKED
                    } else {
                        ChatUsersActivity.TYPE_BANNED
                    }
                )
            }

            ACTION_INVITE_LINKS -> {
                val chat = activity.currentChat
                val info = activity.currentChatInfo
                if (chat != null && info != null) {
                    val fragment = ManageLinksActivity(chat.id, 0L, 0)
                    fragment.setInfo(info, info.exported_invite)
                    activity.presentFragment(fragment)
                }
            }

            ACTION_SHOW_HIDDEN_MESSAGES -> BlockedMessagesHelper.setRevealed(
                activity.currentAccount, activity.dialogId,
                !BlockedMessagesHelper.isRevealed(activity.currentAccount, activity.dialogId),
            )
            ACTION_PINNED_UNPIN_ALL -> activity.bottomOverlayChatText?.callOnClick()
            ACTION_OPEN_IN_DISCUSSION -> openInDiscussionGroup(activity)
            ACTION_ADD_TO_NEWS, ACTION_REMOVE_FROM_NEWS -> activity.inu_toggleNews()

            ACTION_SELECT_RANGE -> fillSelectionGaps(activity)
            ACTION_SEL_SAVE, ACTION_SEL_FORWARD_NO_QUOTE, ACTION_SEL_GALLERY, ACTION_SEL_DOWNLOADS ->
                return selectionMenus[activity]?.let { handleSelectionClick(it, id) } ?: false
            ACTION_SEL_TRANSLATE -> translateSelection(activity)
            ACTION_SEL_PIN -> pinSelection(activity)
            ACTION_SEL_UNPIN -> unpinSelection(activity)

            else -> return false
        }
        return true
    }

    private fun openInDiscussionGroup(activity: ChatActivity) {
        val chat = activity.currentChat ?: return
        val args = Bundle().apply {
            putLong("chat_id", chat.id)
            putInt("message_id", activity.threadId.toInt())
        }
        activity.presentFragment(ChatActivity(args))
    }

    // visibility predicates mirror the matching cells in ChatEditActivity

    private fun canViewAdminLog(chat: TLGen_Chat?): Boolean {
        if (chat == null) return false
        if (!ChatObject.isChannel(chat) && !chat.gigagroup) return false
        return chat.creator || chat.admin_rights != null
    }

    private fun canViewInviteLinks(activity: ChatActivity): Boolean {
        val chat = activity.currentChat ?: return false
        if (!ChatObject.canUserDoAdminAction(chat, ChatObject.ACTION_INVITE)) return false
        val isPrivate = !ChatObject.isPublic(chat)
        return isPrivate || !chat.creator
    }

    private fun openChatUsers(activity: ChatActivity, type: Int) {
        val chat = activity.currentChat ?: return
        val args = Bundle().apply {
            putLong("chat_id", chat.id)
            putInt("type", type)
        }
        val fragment = ChatUsersActivity(args)
        fragment.setInfo(activity.currentChatInfo)
        activity.presentFragment(fragment)
    }

    private fun showGoToMessageDialog(activity: ChatActivity) {
        showInputDialog(
            fragment = activity,
            title = LocaleController.getString(R.string.InuGoToMessage),
            hint = LocaleController.getString(R.string.InuGoToMessagePrompt),
            inputType = InputType.TYPE_CLASS_NUMBER,
        ) { text ->
            val id = text.toIntOrNull() ?: return@showInputDialog false
            if (id <= 0) return@showInputDialog false
            activity.scrollToMessageId(id, 0, true, 0, true, 0)
            true
        }
    }

    // --- pinned panel ---
    // reuses stock's "pin_<dialogId>" key in notifications settings: panel hides
    // when the stored id matches the top pin, so a new pin reopens it automatically.

    private fun stockPinKey(dialogId: Long) = "pin_$dialogId"

    @JvmStatic
    fun onPinnedPanelLongPressed(activity: ChatActivity): Boolean {
        if (activity.pinnedMessageIds.isEmpty()) return false
        val prefs = MessagesController.getNotificationsSettings(activity.currentAccount)
        prefs.edit { putInt(stockPinKey(activity.dialogId), activity.pinnedMessageIds[0]) }
        activity.wasManualScroll = true
        activity.updatePinnedMessageView(true)
        BulletinFactory.createUnpinAllMessagesBulletin(
            activity, 0, true,
            { showPinnedPanel(activity) },
            null,
            activity.resourceProvider,
        )?.show()
        return true
    }

    @JvmStatic
    fun showPinnedPanel(activity: ChatActivity) {
        val prefs = MessagesController.getNotificationsSettings(activity.currentAccount)
        prefs.edit { remove(stockPinKey(activity.dialogId)) }
        activity.wasManualScroll = true
        activity.updatePinnedMessageView(true)
    }

    @JvmStatic
    fun updateShowPinnedMenuItem(activity: ChatActivity, hasPinnedMessages: Boolean) {
        val headerItem = activity.headerItem ?: return
        if (!hasPinnedMessages) {
            headerItem.setSubItemShown(ACTION_SHOW_PINNED_PANEL, false)
            return
        }
        val prefs = MessagesController.getNotificationsSettings(activity.currentAccount)
        val hidden = prefs.getInt(stockPinKey(activity.dialogId), 0) == activity.pinnedMessageIds[0]
        headerItem.setSubItemShown(ACTION_SHOW_PINNED_PANEL, hidden)
    }

    // --- selection action mode ---

    /** the overflow of a message selection, in a chat or in shared media */
    class SelectionMenu internal constructor(
        internal val overflow: ActionBarMenuItem,
        internal val fragment: BaseFragment,
        internal val dialogId: Long,
        internal val topicId: Long,
        internal val selected: Array<SparseArray<MessageObject>>,
        /** null in shared media, which has no translate or pin rows */
        internal val chat: ChatActivity?,
        internal val clearSelection: Runnable,
        internal val forwardWithoutQuote: Runnable,
    ) {
        // #if PLUGINS
        internal var plugins: SelectionPluginMenu? = null
        // #endif
    }

    @JvmStatic
    fun addActionModeItems(activity: ChatActivity, actionMode: ActionBarMenu, anchorAfterId: Int) {
        val item = actionMode.addItemWithWidth(
            ACTION_SELECT_RANGE,
            R.drawable.msg_select_between_solar,
            AndroidUtilities.dp(54f),
            LocaleController.getString(R.string.InuSelectRange),
        )
        val anchor = actionMode.getItem(anchorAfterId)
        if (anchor != null) {
            val targetIndex = actionMode.indexOfChild(anchor) + 1
            actionMode.removeView(item)
            actionMode.addView(item, targetIndex)
        }
        activity.actionModeViews.add(item)

        val overflow = actionMode.addItemWithWidth(
            ACTION_SELECTION_MENU,
            R.drawable.ic_ab_other,
            AndroidUtilities.dp(54f),
            LocaleController.getString(R.string.AccDescrMoreOptions),
        )
        val menu = SelectionMenu(
            overflow,
            activity,
            activity.dialogId,
            activity.topicId,
            activity.selectedMessagesIds,
            activity,
            { activity.clearSelectionMode() },
            { forwardSelectionNoQuote(activity) },
        )
        addSelectionItems(menu)
        selectionMenus[activity] = menu
        activity.actionModeViews.add(overflow)
    }

    @JvmStatic
    fun createSharedMediaMenu(
        layout: SharedMediaLayout,
        fragment: BaseFragment,
        dialogId: Long,
        topicId: Long,
        selected: Array<SparseArray<MessageObject>>,
        actionModeLayout: LinearLayout,
        actionModeViews: ArrayList<View>,
        forward: Utilities.Callback<View>,
    ): SelectionMenu {
        val overflow = ActionBarMenuItem(
            layout.context,
            null,
            fragment.getThemedColor(Theme.key_actionBarActionModeDefaultSelector),
            fragment.getThemedColor(Theme.key_actionBarActionModeDefaultIcon),
            false,
            fragment.resourceProvider,
        )
        overflow.setIcon(R.drawable.ic_ab_other)
        overflow.contentDescription = LocaleController.getString(R.string.AccDescrMoreOptions)
        overflow.isDuplicateParentStateEnabled = false
        overflow.visibility = View.GONE
        overflow.setOnClickListener { overflow.toggleSubMenu() }
        actionModeLayout.addView(
            overflow,
            LinearLayout.LayoutParams(AndroidUtilities.dp(54f), ViewGroup.LayoutParams.MATCH_PARENT),
        )
        actionModeViews.add(overflow)
        val menu = SelectionMenu(
            overflow,
            fragment,
            dialogId,
            topicId,
            selected,
            null,
            { layout.closeActionMode() },
            {
                ChatHelper.clearForwardFlags()
                forward.run(overflow)
                ChatHelper.pendingHideAuthor = true
            },
        )
        overflow.setDelegate { id -> handleSelectionClick(menu, id) }
        addSelectionItems(menu)
        return menu
    }

    private fun addSelectionItems(menu: SelectionMenu) {
        val overflow = menu.overflow
        overflow.addSubItem(
            ACTION_SEL_SAVE,
            R.drawable.msg_saved,
            LocaleController.getString(R.string.InuSaveToSavedMessages),
        )
        overflow.addSubItem(
            ACTION_SEL_FORWARD_NO_QUOTE,
            R.drawable.msg_forward_noquote,
            LocaleController.getString(R.string.InuForwardNoQuote),
        )
        if (menu.chat != null) {
            overflow.addSubItem(
                ACTION_SEL_TRANSLATE,
                R.drawable.msg_translate,
                LocaleController.getString(R.string.TranslateMessage),
            )
        }
        overflow.addSubItem(
            ACTION_SEL_GALLERY,
            R.drawable.msg_gallery,
            LocaleController.getString(R.string.SaveToGallery),
        )
        overflow.addSubItem(
            ACTION_SEL_DOWNLOADS,
            R.drawable.msg_download,
            LocaleController.getString(R.string.SaveToDownloads),
        )
        if (menu.chat != null) {
            overflow.addSubItem(
                ACTION_SEL_PIN,
                R.drawable.msg_pin,
                LocaleController.getString(R.string.PinMessage),
            )
            overflow.addSubItem(
                ACTION_SEL_UNPIN,
                R.drawable.msg_unpin,
                LocaleController.getString(R.string.UnpinMessage),
            )
        }
        // #if PLUGINS
        val source = if (menu.chat != null) MessageActionSource.SELECTION else MessageActionSource.SHARED_MEDIA
        val cells = HashMap<ActionKey, ActionBarMenuSubItem>()
        if (InuConfig.PLUGINS_ENABLED.value) {
            val registered = PluginActions.registeredRows(PluginActions.KIND_MESSAGE, source.placements)
            val byKey = registered.associateBy { it.key }
            for (key in PluginActions.orderMainKeys(PluginActions.KIND_MESSAGE, registered.map { it.key })) {
                val row = byKey.getValue(key)
                cells[key] = overflow.addSubItem(
                    PluginActions.optionIdFor(key),
                    R.drawable.msg_settings_old,
                    row.text ?: "…",
                ).apply {
                    PluginIcons.setIcon(this, row.text ?: "…", row.icon, row.owner, R.drawable.msg_settings_old)
                    visibility = View.GONE
                }
            }
        }
        val submenu = ItemOptions.swipeback(overflow.popupLayout, menu.fragment.resourceProvider)
        submenu.add(R.drawable.ic_ab_back, LocaleController.getString(R.string.Back)) {
            overflow.popupLayout.swipeBack?.closeForeground()
        }
        submenu.addGap()
        val actionsCell = overflow.addSwipeBackItem(
            R.drawable.msg_settings_old,
            null,
            LocaleController.getString(R.string.InuActions),
            submenu.linearLayout,
        ).apply { visibility = View.GONE }
        menu.plugins = SelectionPluginMenu(source, submenu, actionsCell).also { it.cells.putAll(cells) }
        // #endif
    }

    private fun handleSelectionClick(menu: SelectionMenu, id: Int): Boolean {
        when (id) {
            ACTION_SEL_SAVE -> saveSelectionToSavedMessages(menu)
            ACTION_SEL_FORWARD_NO_QUOTE -> menu.forwardWithoutQuote.run()
            ACTION_SEL_GALLERY -> saveSelectionToGallery(menu)
            ACTION_SEL_DOWNLOADS -> saveSelectionToDownloads(menu)
            // #if PLUGINS
            else -> return dispatchSelectionPluginItem(menu, id)
            // #else
            else -> return false
            // #endif
        }
        return true
    }

    @JvmStatic
    fun shouldAnimateEditButton(activity: ChatActivity): Boolean {
        val item = activity.actionBar?.createActionMode()?.getItem(ACTION_SELECT_RANGE) ?: return true
        return item.visibility != View.VISIBLE
    }

    @JvmStatic
    fun updateActionModeVisibility(activity: ChatActivity) {
        val actionMode = activity.actionBar?.createActionMode() ?: return
        actionMode.setItemVisibility(
            ACTION_SELECT_RANGE,
            if (hasUnselectedGap(activity)) View.VISIBLE else View.GONE,
        )
        selectionMenus[activity]?.let(::updateSelectionMenu)
    }

    @JvmStatic
    fun updateSelectionMenu(menu: SelectionMenu) {
        val overflow = menu.overflow
        val chat = menu.chat
        val messages = collectSelected(menu)
        var hasText = false
        var hasMedia = false
        var hasFiles = false
        var canPin = false
        var canUnpin = false
        var allForwardable = true
        for (msg in messages) {
            if (!msg.messageOwner?.message.isNullOrEmpty()) hasText = true
            if (msg.isPhoto || msg.isVideo) hasMedia = true
            if (msg.isDocument || msg.isMusic) hasFiles = true
            if (chat != null && canPinMessage(chat, msg)) {
                if (isPinnedMessage(chat, msg)) {
                    canUnpin = true
                } else {
                    canPin = true
                }
            }
            if (!msg.canForwardMessage()) allForwardable = false
        }
        val account = menu.fragment.currentAccount
        val noForwards = chat?.isPeerNoForwards ?: MessagesController.getInstance(account).isPeerNoForwards(menu.dialogId)
        val canForward = messages.isNotEmpty() && allForwardable && !noForwards
        val canSave = canForward && menu.dialogId != UserConfig.getInstance(account).clientUserId
        val canTranslate = chat != null && hasText && InuConfig.IN_PLACE_TRANSLATION.value
        val canSaveToGallery = hasMedia && canForward
        val canSaveToDownloads = hasFiles && canForward
        overflow.setSubItemShown(ACTION_SEL_SAVE, canSave)
        overflow.setSubItemShown(ACTION_SEL_FORWARD_NO_QUOTE, canForward)
        overflow.setSubItemShown(ACTION_SEL_GALLERY, canSaveToGallery)
        overflow.setSubItemShown(ACTION_SEL_DOWNLOADS, canSaveToDownloads)
        if (chat != null) {
            overflow.setSubItemShown(ACTION_SEL_TRANSLATE, canTranslate)
            overflow.setSubItemShown(ACTION_SEL_PIN, canPin)
            overflow.setSubItemShown(ACTION_SEL_UNPIN, canUnpin)
        }
        val anyShown = messages.none { it.isSendError } && (canSave || canForward || canTranslate || canSaveToGallery || canSaveToDownloads || canPin || canUnpin)
        overflow.visibility = if (anyShown) View.VISIBLE else View.GONE
        // #if PLUGINS
        updateSelectionPluginItems(menu)
        // #endif
    }

    // #if PLUGINS
    private fun dispatchSelectionPluginItem(menu: SelectionMenu, id: Int): Boolean {
        val state = menu.plugins ?: return false
        val row = PluginActions.rowAt(state.rows, id) ?: return false
        PluginActions.dispatch(row, state.surface ?: return false)
        return true
    }

    private fun updateSelectionPluginItems(menu: SelectionMenu) {
        val state = menu.plugins ?: return
        val overflow = menu.overflow
        state.generation++
        val generation = state.generation
        state.pending?.let(AndroidUtilities::cancelRunOnUIThread)
        state.pending = null
        state.rows = emptyList()
        state.surface = null
        for (key in state.cells.keys) overflow.setSubItemShown(PluginActions.optionIdFor(key), false)
        state.actionsCell.visibility = View.GONE

        if (!InuConfig.PLUGINS_ENABLED.value) return
        if (!PluginActions.hasRows(PluginActions.KIND_MESSAGE, state.source.placements)) return
        if (collectSelected(menu).any { it.isSendError }) return
        val pending = Runnable {
            if (state.generation != generation) return@Runnable
            state.pending = null
            val messages = collectSelected(menu)
                .sortedWith(compareBy<MessageObject> { it.messageOwner.date }.thenBy { it.dialogId }.thenBy { it.id })
                .map { it.messageOwner }
            if (messages.isEmpty()) return@Runnable
            val surface = ActionSurface.message(
                menu.fragment.currentAccount,
                menu.dialogId,
                menu.topicId,
                state.source,
                messages,
            )
            state.surface = surface
            PluginActions.render(PluginActions.KIND_MESSAGE, surface) { rows ->
                if (state.generation != generation || collectSelected(menu).isEmpty()) return@render
                state.rows = rows
                val enabled = rows.filter { PluginActions.isEnabled(it.key) }
                val pinnedByKey = enabled.filter { PluginActions.isShownInline(it.key, enabled) }.associateBy { it.key }
                val pinned = PluginActions.orderMainKeys(PluginActions.KIND_MESSAGE, pinnedByKey.keys.toList())
                    .map { pinnedByKey.getValue(it) }
                val visible = pinned.mapTo(HashSet()) { it.key }
                for (key in state.cells.keys) {
                    if (key !in visible) overflow.setSubItemShown(PluginActions.optionIdFor(key), false)
                }
                for (row in pinned) {
                    val cell = state.cells.getOrPut(row.key) {
                        overflow.addSubItem(
                            PluginActions.optionIdFor(row.key),
                            R.drawable.msg_settings_old,
                            row.text,
                        )
                    }
                    PluginIcons.setIcon(cell, row.text, row.icon, row.owner, R.drawable.msg_settings_old)
                    PluginActions.bindSecondaryCallback(cell, row, surface) { overflow.closeSubMenu() }
                    overflow.setSubItemShown(PluginActions.optionIdFor(row.key), true)
                }
                clearSubmenuRows(state.submenu)
                val submenuRows = PluginActions.getSubmenuRows(PluginActions.KIND_MESSAGE, enabled)
                for (row in submenuRows) {
                    PluginIcons.addMenuItem(
                        state.submenu,
                        row.text,
                        row.icon,
                        row.owner,
                        R.drawable.msg_settings_old,
                    ) {
                        dispatchSelectionPluginItem(menu, PluginActions.optionIdFor(row.key))
                        overflow.closeSubMenu()
                    }
                    state.submenu.last?.let { PluginActions.bindSecondaryCallback(it, row, surface) { overflow.closeSubMenu() } }
                }
                state.actionsCell.visibility = if (submenuRows.isEmpty()) View.GONE else View.VISIBLE
                if (enabled.isNotEmpty()) overflow.visibility = View.VISIBLE
            }
        }
        state.pending = pending
        AndroidUtilities.runOnUIThread(pending, SELECTION_RENDER_DEBOUNCE_MS)
    }

    // #endif

    private inline fun forEachSelectedMessage(selected: Array<SparseArray<MessageObject>>, action: (MessageObject) -> Unit) {
        // index 1 (merged dialog) first, then 0; SparseArray iteration is id-ascending within each
        for (a in 1 downTo 0) {
            val arr = selected[a]
            for (i in 0 until arr.size()) action(arr.valueAt(i))
        }
    }

    /** shared media selects stories with the same arrays; they are not messages */
    private fun collectSelected(menu: SelectionMenu): ArrayList<MessageObject> {
        val out = ArrayList<MessageObject>()
        forEachSelectedMessage(menu.selected) { out.add(it) }
        if (out.any { it.storyItem != null }) out.clear()
        return out
    }

    private fun saveSelectionToSavedMessages(menu: SelectionMenu) {
        ChatHelper.forwardToSavedMessages(menu.fragment, collectSelected(menu))
        menu.clearSelection.run()
    }

    private fun forwardSelectionNoQuote(activity: ChatActivity) {
        ChatHelper.clearForwardFlags()
        activity.openForward(true)
        ChatHelper.pendingHideAuthor = true
    }

    private fun translateSelection(activity: ChatActivity) {
        if (!InuConfig.IN_PLACE_TRANSLATION.value) return
        val toLang = TranslateAlert2.getToLanguage()
        val toLangDefault = LocaleController.getInstance().currentLocale.language
        val restricted = RestrictedLanguagesSelectActivity.getRestrictedLanguages()
        val seenGroups = HashSet<Long>()
        var anyStarted = false
        val selected = ArrayList<MessageObject>()
        forEachSelectedMessage(activity.selectedMessagesIds) { selected.add(it) }
        for (msg in selected) {
            val groupId = msg.groupId
            val group = if (groupId != 0L) {
                if (!seenGroups.add(groupId)) continue
                activity.getGroup(groupId)
            } else {
                null
            }
            val target = group?.captionMessage?.takeIf { !it.messageOwner?.message.isNullOrEmpty() } ?: msg
            val fromLang = target.messageOwner?.originalLanguage
            if (fromLang != null && restricted.contains(fromLang)) continue
            // mirror the message menu: a message already in the target language is translated to the app locale
            val toLangValue = if (fromLang == toLang) toLangDefault else toLang
            if (fromLang != null && fromLang == toLangValue) continue
            if (TranslateHelper.startTranslate(activity, msg, group, fromLang, toLangValue)) {
                anyStarted = true
            }
        }
        activity.clearSelectionMode()
        if (!anyStarted) {
            BulletinFactory.of(activity)
                .createErrorBulletin(LocaleController.getString(R.string.InuNothingToTranslate))
                .show()
        }
    }

    private fun requestStoragePermissionIfNeeded(parent: Activity): Boolean {
        if (Build.VERSION.SDK_INT >= 23 && (Build.VERSION.SDK_INT <= 28 || BuildVars.NO_SCOPED_STORAGE) &&
            parent.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            parent.requestPermissions(
                arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
                BasePermissionsActivity.REQUEST_CODE_EXTERNAL_STORAGE,
            )
            return true
        }
        return false
    }

    private fun saveSelectionToDownloads(menu: SelectionMenu) {
        val fragment = menu.fragment
        val parent = fragment.parentActivity ?: return
        if (requestStoragePermissionIfNeeded(parent)) return
        val files = collectSelected(menu).filter { it.isDocument || it.isMusic }
        if (files.isEmpty()) return
        val type = if (files.all { it.isMusic }) BulletinFactory.FileType.AUDIOS else BulletinFactory.FileType.UNKNOWNS
        MediaController.saveFilesFromMessages(parent, fragment.accountInstance, ArrayList(files)) { count ->
            if (count > 0 && fragment.parentActivity != null) {
                BulletinFactory.of(fragment).createDownloadBulletin(type, count, fragment.resourceProvider).show()
            }
        }
        menu.clearSelection.run()
    }

    private fun saveSelectionToGallery(menu: SelectionMenu) {
        val parent = menu.fragment.parentActivity ?: return
        if (requestStoragePermissionIfNeeded(parent)) return
        saveToGallery(menu.fragment, collectSelected(menu))
        menu.clearSelection.run()
    }

    @JvmStatic
    fun saveUncachedVideosToGallery(fragment: BaseFragment, messages: List<MessageObject>): Boolean {
        if (messages.none { it.isVideo && !it.attachPathExists && !it.mediaExists }) return false
        saveToGallery(fragment, messages)
        return true
    }

    private fun saveToGallery(fragment: BaseFragment, messages: List<MessageObject>) {
        val parent = fragment.parentActivity ?: return
        val media = messages.filter { it.isPhoto || it.isVideo }
        val failed = mutableListOf<MessageObject>()
        var saved = 0
        var immediateVideos = 0
        for (msg in media) {
            val composedRound = msg.isRoundVideo && RoundVideoExport.isNeeded(msg)
            val onRoundSaved = if (composedRound) {
                Utilities.Callback<Uri> {
                    if (fragment.parentActivity != null && fragment.fragmentView != null) {
                        BulletinFactory.of(fragment).createDownloadBulletin(BulletinFactory.FileType.VIDEO, fragment.resourceProvider).show()
                    }
                }
            } else {
                null
            }
            if (!ChatActivity.inu_saveMessageToGallery(fragment.currentAccount, parent, msg, onRoundSaved)) {
                failed.add(msg)
            } else if (!composedRound) {
                saved++
                if (msg.isVideo) immediateVideos++
            }
        }
        val uncached = ArrayList(failed.filter { it.isVideo })
        val videos = immediateVideos + uncached.size
        val batchTotal = saved + uncached.size
        val showBulletin = { count: Int ->
            if (count > 0 && fragment.parentActivity != null) {
                val type = when {
                    videos == 0 -> BulletinFactory.FileType.PHOTOS
                    videos == batchTotal -> BulletinFactory.FileType.VIDEOS
                    else -> BulletinFactory.FileType.MEDIA
                }
                BulletinFactory.of(fragment).createDownloadBulletin(type, count, fragment.resourceProvider).show()
            }
        }
        if (uncached.isEmpty()) {
            showBulletin(saved)
            return
        }
        MediaController.inu_saveFilesFromMessages(parent, fragment.accountInstance, uncached, 1) { count ->
            showBulletin(saved + count)
        }
    }

    private fun pinSelection(activity: ChatActivity) {
        val messages = ArrayList<MessageObject>()
        val seenIds = HashSet<Int>()
        forEachSelectedMessage(activity.selectedMessagesIds) { msg ->
            if (seenIds.add(msg.id) && canPinMessage(activity, msg) && !isPinnedMessage(activity, msg)) {
                messages.add(msg)
            }
        }
        if (messages.isEmpty()) return
        showPinMessagesAlert(activity, messages)
        activity.clearSelectionMode()
    }

    private fun unpinSelection(activity: ChatActivity) {
        val messages = ArrayList<MessageObject>()
        val seenIds = HashSet<Int>()
        forEachSelectedMessage(activity.selectedMessagesIds) { msg ->
            if (seenIds.add(msg.id) && canPinMessage(activity, msg) && isPinnedMessage(activity, msg)) {
                messages.add(msg)
            }
        }
        if (messages.isEmpty()) return
        unpinMessages(activity, messages)
        activity.clearSelectionMode()
    }

    private fun canPinMessage(activity: ChatActivity, msg: MessageObject): Boolean {
        if (activity.isInScheduleMode || activity.isThreadChat && !activity.isTopic) return false
        val chat = activity.currentChat
        val user = activity.currentUser
        val allowPin = when {
            chat != null -> msg.dialogId == activity.dialogId &&
                ChatObject.canPinMessages(chat) &&
                !chat.monoforum

            activity.currentEncryptedChat == null -> {
                val info = activity.getCurrentUserInfo()
                !UserObject.isDeleted(user) && info != null && info.can_pin_message
            }

            else -> false
        }
        if (UserObject.isReplyUser(activity.dialogId) || activity.dialogId == UserObject.VERIFY) return false
        return allowPin &&
            msg.id > 0 &&
            (msg.messageOwner.action == null || msg.messageOwner.action is TLGen_MessageAction_messageActionEmpty) &&
            !msg.isExpiredStory &&
            msg.type != MessageObject.TYPE_STORY_MENTION
    }

    private fun isPinnedMessage(activity: ChatActivity, msg: MessageObject): Boolean {
        return msg.dialogId == activity.dialogId && activity.pinnedMessageIds.contains(msg.id) && !msg.isExpiredStory
    }

    private fun showPinMessagesAlert(activity: ChatActivity, messages: ArrayList<MessageObject>) {
        val parent = activity.parentActivity ?: return
        val ids = ArrayList<Int>()
        for (msg in messages) {
            if (canPinMessage(activity, msg) && !isPinnedMessage(activity, msg) && !ids.contains(msg.id)) {
                ids.add(msg.id)
            }
        }
        if (ids.isEmpty()) return

        val builder = AlertDialog.Builder(parent, activity.themeDelegate)
        builder.setTitle(LocaleController.getString(R.string.PinMessageAlertTitle))
        builder.setMessage(LocaleController.formatString(R.string.InuPinMessagesAlert, ids.size))
        builder.setDimAlpha(.5f)

        val user = activity.currentUser
        val chat = activity.currentChat
        val showPeerCheckbox = user != null && !UserObject.isUserSelf(user)
        val showNotifyCheckbox = user == null && chat != null && (ChatObject.isChannel(chat) && chat.megagroup || !ChatObject.isChannel(chat))
        val checks = booleanArrayOf(showNotifyCheckbox, user == null)
        if (showPeerCheckbox || showNotifyCheckbox) {
            val checkIndex = if (showPeerCheckbox) 1 else 0
            val text = if (showPeerCheckbox) {
                LocaleController.formatString("PinAlsoFor", R.string.PinAlsoFor, UserObject.getFirstName(user!!))
            } else {
                LocaleController.getString(R.string.PinNotify)
            }
            val frameLayout = FrameLayout(parent)
            val cell = CheckBoxCell(parent, 1, activity.themeDelegate)
            cell.background = Theme.getSelectorDrawable(false)
            cell.setText(text, "", checks[checkIndex], false)
            cell.setPadding(
                AndroidUtilities.dp(if (LocaleController.isRTL) 16f else 8f),
                0,
                AndroidUtilities.dp(if (LocaleController.isRTL) 8f else 16f),
                0
            )
            frameLayout.addView(cell, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 48, Gravity.TOP or Gravity.LEFT))
            cell.setOnClickListener {
                checks[checkIndex] = !checks[checkIndex]
                cell.setChecked(checks[checkIndex], true)
            }
            builder.setCustomViewOffset(if (showPeerCheckbox) 6 else 9)
            builder.setView(frameLayout)
        }

        builder.setPositiveButton(LocaleController.getString(R.string.PinMessage)) { _, _ ->
            val controller = MessagesController.getInstance(activity.currentAccount)
            for (id in ids) {
                controller.pinMessage(activity.currentChat, activity.currentUser, id, false, !checks[1], checks[0])
            }
            val bulletin = BulletinFactory.createPinMessageBulletin(activity, activity.themeDelegate)
            bulletin.show()
            bulletin.layout.postDelayed({
                try {
                    bulletin.layout.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING)
                } catch (_: Exception) {
                }
            }, 550)
        }
        builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null)
        activity.showDialog(builder.create())
    }

    private fun unpinMessages(activity: ChatActivity, messages: ArrayList<MessageObject>) {
        val controller = MessagesController.getInstance(activity.currentAccount)
        val seenIds = HashSet<Int>()
        for (msg in messages) {
            if (seenIds.add(msg.id) && canPinMessage(activity, msg) && isPinnedMessage(activity, msg)) {
                controller.pinMessage(activity.currentChat, activity.currentUser, msg.id, true, false, false)
            }
        }
    }

    private data class GapInfo(val targetIndex: Int, val from: Int, val to: Int)

    private fun gapInfo(activity: ChatActivity): GapInfo? {
        val a = activity.selectedMessagesIds[0].size()
        val b = activity.selectedMessagesIds[1].size()
        val targetIndex = when {
            a >= 2 && b == 0 -> 0
            b >= 2 && a == 0 -> 1
            else -> return null
        }
        val arr = activity.selectedMessagesIds[targetIndex]
        var from = -1
        var to = -1
        activity.messages.forEachIndexed { i, msg ->
            if ((if (msg.dialogId == activity.dialogId) 0 else 1) == targetIndex && arr.indexOfKey(msg.id) >= 0) {
                if (from < 0) from = i
                to = i
            }
        }
        if (from < 0 || from == to) return null
        return GapInfo(targetIndex, from, to)
    }

    private inline fun forEachGapMessage(
        activity: ChatActivity,
        info: GapInfo,
        action: (MessageObject) -> Boolean,
    ) {
        val arr = activity.selectedMessagesIds[info.targetIndex]
        for (i in info.from + 1 until info.to) {
            val msg = activity.messages[i]
            if ((if (msg.dialogId == activity.dialogId) 0 else 1) != info.targetIndex) continue
            val id = msg.id
            if (id == 0 || id < 0 && !msg.isSendError) continue
            if (arr.indexOfKey(id) >= 0) continue
            if (BlockedMessagesHelper.shouldHide(msg)) continue
            if (!action(msg)) return
        }
    }

    private fun hasUnselectedGap(activity: ChatActivity): Boolean {
        val info = gapInfo(activity) ?: return false
        var found = false
        forEachGapMessage(activity, info) {
            found = true
            false
        }
        return found
    }

    private fun fillSelectionGaps(activity: ChatActivity) {
        val info = gapInfo(activity) ?: return
        val candidates = ArrayList<MessageObject>()
        forEachGapMessage(activity, info) {
            candidates.add(it)
            true
        }
        if (candidates.isEmpty()) return
        for (i in candidates.indices) {
            activity.addToSelectedMessages(candidates[i], false, i == candidates.size - 1)
        }
        activity.updateActionModeTitle()
        activity.updateVisibleRows()
    }

    private class AvatarModeration(val canRestrict: Boolean, val canBan: Boolean)

    private fun resolveModeration(activity: ChatActivity, peerId: Long): AvatarModeration {
        val chat = activity.currentChat
        if (chat == null || !ChatObject.canBlockUsers(chat)) return AvatarModeration(false, false)
        // can't moderate yourself, nor the chat posting as itself
        if (peerId == UserConfig.getInstance(activity.currentAccount).clientUserId || peerId == -chat.id) {
            return AvatarModeration(false, false)
        }
        // the linked broadcast channel (its auto-forwarded posts + comments) isn't a moderable member
        if (peerId < 0 && activity.currentChatInfo?.linked_chat_id == -peerId) return AvatarModeration(false, false)
        // never offer moderation on admins/owners
        val isPrivileged = run {
            if (ChatObject.isChannel(chat)) return@run activity.messagesController.getAdminInChannel(peerId, chat.id) != null
            val participant = activity.currentChatInfo?.participants?.participants
                ?.firstOrNull { it.user_id == peerId }
            return@run participant is TLRPC.TL_chatParticipantAdmin || participant is TLRPC.TL_chatParticipantCreator
        }
        if (isPrivileged) return AvatarModeration(false, false)
        // channel senders can only be banned
        val canRestrict = peerId > 0 && ChatObject.isChannel(chat) && chat.megagroup && !chat.gigagroup
        return AvatarModeration(canRestrict = canRestrict, canBan = true)
    }

    @JvmStatic
    fun avatarMenuExtras(activity: ChatActivity, peerId: Long): Array<AvatarPreviewer.MenuItem> {
        val moderation = resolveModeration(activity, peerId)
        val items = ArrayList<AvatarPreviewer.MenuItem>(2)
        if (moderation.canRestrict) items.add(AvatarPreviewer.MenuItem.INU_RESTRICT)
        if (moderation.canBan) items.add(AvatarPreviewer.MenuItem.INU_BAN)
        return items.toTypedArray()
    }

    @JvmStatic
    fun handleAvatarMenuClick(item: AvatarPreviewer.MenuItem, activity: ChatActivity, peerId: Long, name: String): Boolean {
        when (item) {
            AvatarPreviewer.MenuItem.INU_RESTRICT -> restrictPeer(activity, peerId)
            AvatarPreviewer.MenuItem.INU_BAN -> banPeer(activity, peerId, name)
            else -> return false
        }
        return true
    }

    @JvmStatic
    fun finalizeAvatarMenu(options: ItemOptions, activity: ChatActivity, peerId: Long, name: String): ItemOptions {
        val moderation = resolveModeration(activity, peerId)
        options.addIf(moderation.canRestrict, R.drawable.msg_block, LocaleController.getString(R.string.Restrict)) {
            restrictPeer(activity, peerId)
        }
        options.addIf(moderation.canBan, R.drawable.msg_user_remove, LocaleController.getString(R.string.BanUser), true) {
            banPeer(activity, peerId, name)
        }
        return options
    }

    private fun restrictPeer(activity: ChatActivity, peerId: Long) {
        val chat = activity.currentChat ?: return
        val req = TLMethod_channels_getParticipant()
        req.channel = MessagesController.getInputChannel(chat)
        req.participant = activity.messagesController.getInputPeer(peerId)
        activity.connectionsManager.sendRequest(req) { response, _ ->
            AndroidUtilities.runOnUIThread {
                val participant = (response as? TLGen_channels_ChannelParticipant)?.participant
                openRightsEditor(activity, peerId, participant?.banned_rights, participant?.rank)
            }
        }
    }

    private fun openRightsEditor(
        activity: ChatActivity,
        peerId: Long,
        bannedRights: TLRPC.TL_chatBannedRights?,
        rank: String?,
    ) {
        val chat = activity.currentChat ?: return
        val fragment = ChatRightsEditActivity(
            peerId, chat.id, null, chat.default_banned_rights, bannedRights, rank ?: "",
            ChatRightsEditActivity.TYPE_BANNED, true, false, null,
        )
        activity.presentFragment(fragment)
    }

    private fun banPeer(activity: ChatActivity, peerId: Long, name: String) {
        val parentActivity = activity.parentActivity ?: return
        val chat = activity.currentChat ?: return
        AlertDialog.Builder(parentActivity, activity.resourceProvider)
            .setTitle(LocaleController.getString(R.string.BanUser))
            .setMessage(LocaleController.formatString(R.string.InuBanUserConfirm, name))
            .setPositiveButton(LocaleController.getString(R.string.BanUser)) { _, _ ->
                activity.messagesController.deleteParticipantFromChat(chat.id, activity.messagesController.getInputPeer(peerId))
                if (BulletinFactory.canShowBulletin(activity)) {
                    val text = AndroidUtilities.replaceTags(
                        LocaleController.formatString(R.string.UserRemovedFromChatHint, name, chat.title),
                    )
                    BulletinFactory.of(activity).createSimpleBulletin(R.raw.ic_ban, text).show()
                }
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
            .redPositive()
    }
}
