package desu.inugram.helpers.security

import android.app.Activity
import android.content.Context
import androidx.core.content.edit
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.DialogObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.tl.TL_stars
import org.telegram.tlgen.TLGen_Contact
import org.telegram.tlgen.TLGen_Dialog
import org.telegram.tlgen.TLGen_PrivacyRule
import org.telegram.tlgen.TLGen_PrivacyRule_privacyValueAllowChatParticipants
import org.telegram.tlgen.TLGen_PrivacyRule_privacyValueAllowUsers
import org.telegram.tlgen.TLGen_PrivacyRule_privacyValueDisallowChatParticipants
import org.telegram.tlgen.TLGen_PrivacyRule_privacyValueDisallowUsers
import org.telegram.tlgen.TLGen_TopPeer
import org.telegram.tlgen.TLGen_payments_StarsStatus
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.LauncherIconController
import org.telegram.ui.LauncherIconController.LauncherIcon
import org.telegram.utils.server.config.ConfigBoolean
import desu.inugram.helpers.InuUtils

// "Hidden chats" aka "Paranoia mode": a per-account set of dialogs that vanishes from every surface while
// paranoia mode is on. Secret (encrypted) chats are hidden unconditionally in that mode.
// State lives in its own prefs file (like PasscodeHelper) so it never lands in settings backups.
object ParanoiaHelper {
    private val prefs by lazy {
        ApplicationLoader.applicationContext.getSharedPreferences("inugram_hidden", Context.MODE_PRIVATE)
    }

    @Volatile
    private var paranoiaCache: Boolean? = null

    // immutable snapshots, swapped wholesale on mutation → lock-free reads from any thread.
    @Volatile
    private var hiddenCache: Map<Int, Set<Long>>? = null

    fun isParanoia(): Boolean =
        paranoiaCache ?: prefs.getBoolean("paranoia", false).also { paranoiaCache = it }

    @JvmStatic
    fun isHidden(account: Int, dialogId: Long): Boolean {
        if (!isParanoia()) return false
        if (DialogObject.isFolderDialogId(dialogId)) return false
        if (DialogObject.isEncryptedDialog(dialogId)) return true
        // service notifications (login codes, etc.) — never hide, would lock user out
        if (dialogId == 777000L) return false
        val selected = getHidden(account).contains(dialogId)
        return if (whitelist) !selected else selected
    }

    @JvmStatic
    fun hidesArchiveFolder(account: Int, hasArchivedChats: Boolean): Boolean =
        isParanoia() && !hasArchivedChats && !MessagesController.getInstance(account).getStoriesController().hasHiddenStories()

    fun getHidden(account: Int): Set<Long> {
        val cache = hiddenCache ?: loadAll().also { hiddenCache = it }
        return cache[account] ?: emptySet()
    }

    private fun loadAll(): Map<Int, Set<Long>> {
        val map = HashMap<Int, Set<Long>>()
        for (a in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            val stored = prefs.getStringSet("hiddenChats$a", null) ?: continue
            map[a] = stored.mapNotNull { it.toLongOrNull() }.toHashSet()
        }
        return map
    }

    fun setHidden(account: Int, ids: Collection<Long>) {
        prefs.edit { putStringSet("hiddenChats$account", ids.map(Long::toString).toHashSet()) }
        hiddenCache = null
        reconcileLauncherShortcut()
    }

    var whitelist: Boolean
        get() = prefs.getBoolean("whitelist", false)
        set(value) = prefs.edit { putBoolean("whitelist", value) }

    var hideSettings: Boolean
        get() = prefs.getBoolean("hideSettings", false)
        set(value) = prefs.edit { putBoolean("hideSettings", value) }

    // opt-in: drop the Inugram entry from stock Settings while armed
    @JvmStatic
    fun shouldHideSettings(): Boolean = isParanoia() && hideSettings

    var disableNotifications: Boolean
        get() = prefs.getBoolean("disableNotifications", false)
        set(value) = prefs.edit { putBoolean("disableNotifications", value) }

    // opt-in: silence all notifications while armed.
    @JvmStatic
    fun shouldSuppressNotifications(): Boolean = isParanoia() && disableNotifications

    var hideOtherAccounts: Boolean
        get() = prefs.getBoolean("hideOtherAccounts", false)
        set(value) = prefs.edit { putBoolean("hideOtherAccounts", value) }

    // opt-in: while armed, hide every account except the active one from switchers.
    @JvmStatic
    fun hidesOtherAccounts(): Boolean = isParanoia() && hideOtherAccounts

    var hideFolders: Boolean
        get() = prefs.getBoolean("hideFolders", false)
        set(value) = prefs.edit { putBoolean("hideFolders", value) }

    // opt-in: collapse the folder tab strip and "Add to folder" submenu while armed.
    @JvmStatic
    fun shouldHideFolders(): Boolean = isParanoia() && hideFolders

    // read on every story hot path (per dialog cell), so keep it off SharedPreferences.
    @Volatile
    private var hideMyStoriesCache: Boolean? = null

    var hideMyStories: Boolean
        get() = hideMyStoriesCache ?: prefs.getBoolean("hideMyStories", false).also { hideMyStoriesCache = it }
        set(value) {
            prefs.edit { putBoolean("hideMyStories", value) }
            hideMyStoriesCache = value
        }

    // opt-in: while armed, act as if we never posted a story (own ring, profile tabs, story archive).
    @JvmStatic
    fun shouldHideMyStories(): Boolean = isParanoia() && hideMyStories

    @JvmStatic
    fun hidesStoriesOf(account: Int, dialogId: Long): Boolean =
        shouldHideMyStories() && dialogId == UserConfig.getInstance(account).clientUserId

    var hideStars: Boolean
        get() = prefs.getBoolean("hideStars", false)
        set(value) = prefs.edit { putBoolean("hideStars", value) }

    var hideGram: Boolean
        get() = prefs.getBoolean("hideGram", false)
        set(value) = prefs.edit { putBoolean("hideGram", value) }

    @JvmStatic
    fun shouldHideWallet(): Boolean = isParanoia() && hideGram

    @JvmStatic
    fun wrapWalletAvailable(config: ConfigBoolean): ConfigBoolean = object : ConfigBoolean by config {
        override fun get() = config.get() && !shouldHideWallet()
    }

    @JvmStatic
    fun shouldHideStars(ton: Boolean): Boolean = isParanoia() && if (ton) hideGram else hideStars

    @JvmStatic
    fun shouldHideRevenue(account: Int, dialogId: Long, ton: Boolean): Boolean =
        shouldHideStars(ton) && dialogId == UserConfig.getInstance(account).clientUserId

    @JvmStatic
    fun filterStarsBalance(ton: Boolean, balance: TL_stars.StarsAmount): TL_stars.StarsAmount = when {
        !shouldHideStars(ton) -> balance
        ton -> TL_stars.TL_starsTonAmount()
        else -> TL_stars.StarsAmount.ofStars(0)
    }

    @JvmStatic
    fun filterStarsStatus(ton: Boolean, status: TLGen_payments_StarsStatus) {
        if (!shouldHideStars(ton)) return
        status.balance = filterStarsBalance(ton, status.balance)
        status.history.clear()
        status.flags = status.flags and 1.inv()
        status.next_offset = null
    }

    var disguiseIcon: Boolean
        get() = prefs.getBoolean("disguiseIcon", false)
        set(value) = prefs.edit { putBoolean("disguiseIcon", value) }

    // opt-in: expose a launcher long-press shortcut to enter paranoia mode.
    var launcherShortcut: Boolean
        get() = prefs.getBoolean("launcherShortcut", false)
        set(value) = prefs.edit { putBoolean("launcherShortcut", value) }

    // an exit code and at least one picked chat on any account, since the mode itself is global.
    fun canEnterParanoia(): Boolean =
        hasExitCode() && (0 until UserConfig.MAX_ACCOUNT_COUNT).any {
            UserConfig.getInstance(it).isClientActivated && getHidden(it).isNotEmpty()
        }

    // stored as user id, account indices shift on logout. 0 = stay on the current account.
    var enterAccountUserId: Long
        get() = prefs.getLong("enterAccount", 0L)
        set(value) = prefs.edit { putLong("enterAccount", value) }

    fun getEnterAccount(): Int? {
        val userId = enterAccountUserId.takeIf { it != 0L } ?: return null
        return (0 until UserConfig.MAX_ACCOUNT_COUNT).firstOrNull {
            UserConfig.getInstance(it).isClientActivated && UserConfig.getInstance(it).clientUserId == userId
        }
    }

    // shown only when armed-able and not already armed (while armed it must vanish).
    @JvmStatic
    fun shouldShowLauncherShortcut(): Boolean =
        launcherShortcut && !isParanoia() && canEnterParanoia()

    // force the toggle off once its preconditions no longer hold (e.g. hidden set cleared).
    private fun reconcileLauncherShortcut() {
        if (launcherShortcut && !canEnterParanoia()) launcherShortcut = false
    }

    @Volatile
    private var disguisedCache: Boolean? = null

    // opt-in: while armed, masquerade as stock Telegram (icon + launcher name + in-app branding).
    // constant per process (toggling restarts the app), so cache it for animation hot-path callers.
    @JvmStatic
    fun isDisguised(): Boolean = disguisedCache ?: (isParanoia() && disguiseIcon).also { disguisedCache = it }

    @JvmStatic
    fun filterLauncherIcons(icons: MutableList<LauncherIcon>) {
        if (isDisguised()) {
            icons.remove(LauncherIcon.DEFAULT)
            icons.remove(LauncherIcon.STOCK)
            val disguiseIdx = icons.indexOf(LauncherIcon.DISGUISE)
            if (disguiseIdx != -1) {
                icons.removeAt(disguiseIdx)
                icons.add(0, LauncherIcon.DISGUISE)
            }
        } else {
            icons.remove(LauncherIcon.DISGUISE)
        }
    }

    private fun enableDisguise() {
        val current = LauncherIcon.values().firstOrNull { LauncherIconController.isEnabled(it) } ?: LauncherIcon.DEFAULT
        prefs.edit { putString("savedIcon", current.name) }
        LauncherIconController.setIcon(LauncherIcon.DISGUISE)
    }

    private fun disableDisguise() {
        val saved = prefs.getString("savedIcon", null) ?: return
        prefs.edit { remove("savedIcon") }
        val icon = runCatching { LauncherIcon.valueOf(saved) }.getOrNull() ?: LauncherIcon.DEFAULT
        LauncherIconController.setIcon(icon)
    }

    fun hasExitCode(): Boolean = prefs.contains("exitHash")

    fun setExitCode(code: String) {
        SecretHash.store(prefs, "exitHash", "exitSalt", code.trim())
        reconcileLauncherShortcut()
    }

    // strips hidden peers from frequent-contacts hints (search "People" row + app shortcuts).
    @JvmStatic
    fun filterTopPeers(account: Int, peers: MutableList<TLGen_TopPeer>) {
        if (!isParanoia()) return
        peers.removeAll { isHidden(account, DialogObject.getPeerDialogId(it.peer)) }
    }

    // every consumer of getAllDialogs() (pickers, share sheets, mention suggestions) reads through this.
    // while armed it hands out a copy, so callers that mutate the result must use `allDialogs` directly.
    @JvmStatic
    fun filterDialogs(account: Int, dialogs: ArrayList<TLGen_Dialog>): ArrayList<TLGen_Dialog> {
        if (!isParanoia()) return dialogs
        return dialogs.filterTo(ArrayList()) { !isHidden(account, it.id) }
    }

    @JvmStatic
    fun filterContacts(account: Int, list: MutableList<TLGen_Contact>) {
        if (!isParanoia()) return
        list.removeAll { isHidden(account, it.user_id) }
    }

    // blocked peers: hidden ones never enter the loaded list, so paging offsets and the total
    // count have to account for what was skipped. a set, not a counter — blocking an already-skipped
    // peer again must not drift the offset.
    private val skippedBlocked = Array(UserConfig.MAX_ACCOUNT_COUNT) { HashSet<Long>() }

    @JvmStatic
    fun skipBlockedPeer(account: Int, peerId: Long): Boolean {
        if (!isHidden(account, peerId)) return false
        skippedBlocked[account].add(peerId)
        return true
    }

    @JvmStatic
    fun getSkippedBlocked(account: Int): Int = skippedBlocked[account].size

    @JvmStatic
    fun unskipBlockedPeer(account: Int, peerId: Long): Boolean {
        if (!isHidden(account, peerId)) return false
        skippedBlocked[account].remove(peerId)
        return true
    }

    @JvmStatic
    fun resetSkippedBlocked(account: Int) {
        skippedBlocked[account].clear()
    }

    @JvmStatic
    fun adjustBlockedTotal(account: Int, total: Int): Int =
        if (total <= 0) total else (total - skippedBlocked[account].size).coerceAtLeast(0)

    private class StrippedExceptions {
        val allowed = ArrayList<Long>()
        val disallowed = ArrayList<Long>()
    }

    private val strippedExceptions = HashMap<Long, StrippedExceptions>()

    private fun getExceptionsKey(account: Int, type: Int): Long = account.toLong() shl 32 or type.toLong()

    @JvmStatic
    fun filterPrivacyRules(account: Int, type: Int, rules: MutableList<TLGen_PrivacyRule>?) {
        val key = getExceptionsKey(account, type)
        if (!isParanoia()) {
            strippedExceptions.remove(key)
            return
        }
        // an empty list carries no information about what the server still holds, so it must not clear
        // what a previous pass stashed, or the ids it holds would never make it back into the next upload.
        if (rules.isNullOrEmpty()) return
        val stripped = StrippedExceptions()
        for (rule in rules) {
            when (rule) {
                is TLGen_PrivacyRule_privacyValueAllowUsers -> stripUsers(account, rule.users, stripped.allowed)
                is TLGen_PrivacyRule_privacyValueDisallowUsers -> stripUsers(account, rule.users, stripped.disallowed)
                is TLGen_PrivacyRule_privacyValueAllowChatParticipants -> stripChats(account, rule.chats, stripped.allowed)
                is TLGen_PrivacyRule_privacyValueDisallowChatParticipants -> stripChats(account, rule.chats, stripped.disallowed)
            }
        }
        if (stripped.allowed.isEmpty() && stripped.disallowed.isEmpty()) {
            strippedExceptions.remove(key)
        } else {
            strippedExceptions[key] = stripped
        }
    }

    private fun stripUsers(account: Int, users: MutableList<Long>, into: MutableList<Long>) {
        users.removeAll { if (isHidden(account, it)) into.add(it) else false }
    }

    private fun stripChats(account: Int, chats: MutableList<Long>, into: MutableList<Long>) {
        chats.removeAll { if (isHidden(account, -it)) into.add(-it) else false }
    }

    // the exception editor rebuilds the whole rule set out of what it was given, so ids stripped on
    // load have to go back in before it uploads, or they would be dropped server-side.
    @JvmStatic
    fun restorePrivacyExceptions(account: Int, type: Int, allowed: MutableList<Long>, disallowed: MutableList<Long>) {
        val stripped = strippedExceptions[getExceptionsKey(account, type)] ?: return
        stripped.allowed.forEach { if (!allowed.contains(it) && !disallowed.contains(it)) allowed.add(it) }
        stripped.disallowed.forEach { if (!allowed.contains(it) && !disallowed.contains(it)) disallowed.add(it) }
    }

    @JvmStatic
    fun stripPrivacyExceptions(account: Int, allowed: MutableList<Long>, disallowed: MutableList<Long>) {
        if (!isParanoia()) return
        allowed.removeAll { isHidden(account, it) }
        disallowed.removeAll { isHidden(account, it) }
    }

    @JvmStatic
    fun anyHidden(account: Int, ids: Collection<Long>): Boolean {
        if (!isParanoia()) return false
        return ids.any { isHidden(account, it) }
    }

    @JvmStatic
    fun matchesExitCode(query: String?): Boolean {
        if (!isParanoia() || query.isNullOrBlank()) return false
        return SecretHash.verify(prefs, "exitHash", "exitSalt", query.trim())
    }

    fun enableParanoia(fragment: BaseFragment) {
        fragment.parentActivity?.let { enableParanoia(it) }
    }

    fun disableParanoia(fragment: BaseFragment) {
        fragment.parentActivity?.let { disableParanoia(it) }
    }

    fun enableParanoia(activity: Activity) = setParanoia(activity, true)

    fun disableParanoia(activity: Activity) = setParanoia(activity, false)

    private fun setParanoia(activity: Activity, value: Boolean) {
        if (value) {
            if (disguiseIcon) enableDisguise()
            getEnterAccount()?.takeIf { it != UserConfig.selectedAccount }?.let { account ->
                UserConfig.selectedAccount = account
                // stock saveConfig is async, and we restart right away
                UserConfig.getInstance(0).preferences.edit(commit = true) { putInt("selectedAccount", account) }
            }
        } else {
            disableDisguise()
        }
        // need commit synchronously
        prefs.edit(commit = true) { putBoolean("paranoia", value) }
        paranoiaCache = value
        InuUtils.restartApp(activity)
    }
}
