package desu.inugram.ui.settings

import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.view.View
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.ShortcutHelper
import desu.inugram.helpers.dialogs.AccountOrderHelper
import desu.inugram.helpers.security.ParanoiaHelper
import desu.inugram.helpers.security.PasscodeHelper
import desu.inugram.ui.createAccountPopup
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Cells.TextCheckCell
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.GroupCreateActivity
import org.telegram.ui.Stories.recorder.ButtonWithCounterView

class ParanoiaActivity : SettingsPageActivity() {
    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuParanoiaMode)

    override fun createView(context: Context): View {
        val view = super.createView(context)
        attachStickyButton(view, buildEnableButton(context))
        return view
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuParanoiaModeInfo)))

        val count = ParanoiaHelper.getHidden(currentAccount).size
        val whitelist = ParanoiaHelper.whitelist
        items.add(
            UItem.asButton(
                SET_CODE,
                R.drawable.msg_permissions,
                LocaleController.getString(
                    if (ParanoiaHelper.hasExitCode()) R.string.InuParanoiaExitCodeChange
                    else R.string.InuParanoiaExitCodeSet
                )
            )
        )
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuParanoiaExitCodeInfo)))

        items.add(
            CheckCellFactory.of(
                TOGGLE_WHITELIST,
                LocaleController.getString(R.string.InuParanoiaWhitelist),
                null,
                R.drawable.outline_shield_check,
                whitelist,
                null,
            )
        )
        items.add(
            UItem.asButton(
                SELECT_CHATS,
                if (whitelist) R.drawable.msg2_chats_add else R.drawable.msg_chats_remove,
                LocaleController.getString(
                    if (whitelist) R.string.InuParanoiaSelectWhitelist
                    else R.string.InuParanoiaSelect
                ),
                LocaleController.formatString(R.string.InuParanoiaCount, count)
            )
        )
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuParanoiaSelectInfo)))

        if (getSelectableAccounts().size >= 2) {
            val enterAccount = ParanoiaHelper.getEnterAccount()
            items.add(
                UItem.asButton(
                    SELECT_ENTER_ACCOUNT,
                    R.drawable.msg_openprofile,
                    LocaleController.getString(R.string.InuParanoiaEnterAccount),
                    if (enterAccount == null) LocaleController.getString(R.string.InuParanoiaEnterAccountCurrent)
                    else UserObject.getUserName(UserConfig.getInstance(enterAccount).currentUser)
                )
            )
            items.add(UItem.asShadow(null))
        }

        items.add(
            CheckCellFactory.of(
                TOGGLE_LAUNCHER_SHORTCUT,
                LocaleController.getString(R.string.InuParanoiaLauncherShortcut),
                null,
                R.drawable.msg_home,
                ParanoiaHelper.launcherShortcut,
                null,
            )
        )
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuParanoiaLauncherShortcutInfo)))

        items.add(
            UItem.asCheck(
                TOGGLE_HIDE_OTHER_ACCOUNTS,
                LocaleController.getString(R.string.InuParanoiaHideOtherAccounts)
            ).setChecked(ParanoiaHelper.hideOtherAccounts)
        )
        items.add(
            UItem.asCheck(
                TOGGLE_HIDE_FOLDERS,
                LocaleController.getString(R.string.InuParanoiaHideFolders)
            ).setChecked(ParanoiaHelper.hideFolders)
        )
        items.add(
            UItem.asCheck(
                TOGGLE_HIDE_MY_STORIES,
                LocaleController.getString(R.string.InuParanoiaHideMyStories)
            ).setChecked(ParanoiaHelper.hideMyStories)
        )
        items.add(
            UItem.asCheck(
                TOGGLE_HIDE_STARS,
                LocaleController.getString(R.string.InuParanoiaHideStars)
            ).setChecked(ParanoiaHelper.hideStars)
        )
        items.add(
            UItem.asCheck(
                TOGGLE_HIDE_GRAM,
                LocaleController.getString(R.string.InuParanoiaHideGram)
            ).setChecked(ParanoiaHelper.hideGram)
        )
        items.add(
            UItem.asCheck(
                TOGGLE_DISABLE_NOTIFICATIONS,
                LocaleController.getString(R.string.InuParanoiaDisableNotifications)
            ).setChecked(ParanoiaHelper.disableNotifications)
        )
        items.add(
            UItem.asCheck(
                TOGGLE_HIDE_SETTINGS,
                LocaleController.getString(R.string.InuHideInugramSettings)
            ).setChecked(ParanoiaHelper.hideSettings)
        )
        items.add(
            UItem.asCheck(
                TOGGLE_DISGUISE,
                LocaleController.getString(R.string.InuParanoiaDisguise)
            ).setChecked(ParanoiaHelper.disguiseIcon)
        )
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuParanoiaDisguiseInfo)))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            SELECT_CHATS -> openPicker()
            SET_CODE -> showCodeDialog()
            SELECT_ENTER_ACCOUNT -> showEnterAccountPopup(view)
            TOGGLE_WHITELIST -> {
                ParanoiaHelper.whitelist = !ParanoiaHelper.whitelist
                listView.adapter.update(true)
            }

            TOGGLE_LAUNCHER_SHORTCUT -> {
                if (!ParanoiaHelper.launcherShortcut && !ParanoiaHelper.canEnterParanoia()) {
                    BulletinFactory.of(this)
                        .createErrorBulletin(LocaleController.getString(R.string.InuParanoiaNeedSetup))
                        .show()
                    return
                }
                ParanoiaHelper.launcherShortcut = !ParanoiaHelper.launcherShortcut
                listView.adapter.update(true)
                syncShortcut()
            }

            TOGGLE_DISGUISE -> toggleCheck(view, ParanoiaHelper.disguiseIcon) { ParanoiaHelper.disguiseIcon = it }
            TOGGLE_HIDE_OTHER_ACCOUNTS -> toggleCheck(view, ParanoiaHelper.hideOtherAccounts) { ParanoiaHelper.hideOtherAccounts = it }
            TOGGLE_HIDE_FOLDERS -> toggleCheck(view, ParanoiaHelper.hideFolders) { ParanoiaHelper.hideFolders = it }
            TOGGLE_HIDE_MY_STORIES -> toggleCheck(view, ParanoiaHelper.hideMyStories) { ParanoiaHelper.hideMyStories = it }
            TOGGLE_HIDE_STARS -> toggleCheck(view, ParanoiaHelper.hideStars) { ParanoiaHelper.hideStars = it }
            TOGGLE_HIDE_GRAM -> toggleCheck(view, ParanoiaHelper.hideGram) { ParanoiaHelper.hideGram = it }
            TOGGLE_DISABLE_NOTIFICATIONS -> toggleCheck(view, ParanoiaHelper.disableNotifications) { ParanoiaHelper.disableNotifications = it }
            TOGGLE_HIDE_SETTINGS -> toggleCheck(view, ParanoiaHelper.hideSettings) { ParanoiaHelper.hideSettings = it }
        }
    }

    private fun syncShortcut() {
        parentActivity?.let { ShortcutHelper.sync(it) }
    }

    private inline fun toggleCheck(view: View, current: Boolean, set: (Boolean) -> Unit) {
        val new = !current
        set(new)
        (view as? TextCheckCell)?.isChecked = new
    }

    private fun buildEnableButton(ctx: Context): View =
        ButtonWithCounterView(ctx, true, resourceProvider).setRound().apply {
            setText(LocaleController.getString(R.string.InuParanoiaEnable), false)
            setOnClickListener { tryEnableParanoia() }
        }

    private fun openPicker() {
        val args = Bundle().apply {
            putBoolean("isNeverShare", true)
            putInt("chatAddType", 2)
            putBoolean("inu_allowChannels", true)
        }
        val fragment = GroupCreateActivity(args)
        fragment.select(ArrayList(ParanoiaHelper.getHidden(currentAccount)), false, false)
        fragment.setDelegate { _, _, ids ->
            ParanoiaHelper.setHidden(currentAccount, ids)
            listView.adapter.update(true)
            syncShortcut()
        }
        presentFragment(fragment)
    }

    private fun getSelectableAccounts(): List<Int> =
        (0 until UserConfig.MAX_ACCOUNT_COUNT)
            .filterTo(ArrayList()) { UserConfig.getInstance(it).isClientActivated && !PasscodeHelper.isAccountHidden(it) }
            .also { AccountOrderHelper.sort(it) }

    private fun showEnterAccountPopup(anchor: View) {
        val enterAccount = ParanoiaHelper.getEnterAccount()
        createAccountPopup(this, anchor, getSelectableAccounts(), enterAccount ?: -1) { account ->
            ParanoiaHelper.enterAccountUserId = UserConfig.getInstance(account).clientUserId
            listView.adapter.update(true)
        }
            .addGap()
            .addChecked(enterAccount == null, LocaleController.getString(R.string.InuParanoiaEnterAccountCurrent)) {
                ParanoiaHelper.enterAccountUserId = 0L
                listView.adapter.update(true)
            }
            .setGravity(Gravity.RIGHT)
            .show()
    }

    private fun showCodeDialog() {
        showInputDialog(
            fragment = this,
            title = LocaleController.getString(R.string.InuParanoiaExitCode),
            hint = LocaleController.getString(R.string.InuParanoiaExitCodeHint),
        ) { code ->
            if (code.isEmpty()) {
                BulletinFactory.of(this)
                    .createErrorBulletin(LocaleController.getString(R.string.InuParanoiaExitCodeEmpty))
                    .show()
                return@showInputDialog false
            }
            ParanoiaHelper.setExitCode(code)
            listView.adapter.update(true)
            syncShortcut()
            BulletinFactory.of(this)
                .createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.InuParanoiaExitCodeSaved))
                .show()
            true
        }
    }

    private fun tryEnableParanoia() {
        if (!ParanoiaHelper.canEnterParanoia()) {
            BulletinFactory.of(this)
                .createErrorBulletin(LocaleController.getString(R.string.InuParanoiaNeedSetup))
                .show()
            return
        }
        val ctx = parentActivity ?: return
        val dialog = AlertDialog.Builder(ctx, resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuParanoiaEnable))
            .setMessage(LocaleController.getString(R.string.InuParanoiaEnableConfirm))
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .setPositiveButton(LocaleController.getString(R.string.InuParanoiaEnable)) { _, _ ->
                ParanoiaHelper.enableParanoia(this)
            }
            .create()
        showDialog(dialog)
    }

    companion object {
        private val SELECT_CHATS = InuUtils.generateId()
        private val SET_CODE = InuUtils.generateId()
        private val SELECT_ENTER_ACCOUNT = InuUtils.generateId()
        private val TOGGLE_WHITELIST = InuUtils.generateId()
        private val TOGGLE_LAUNCHER_SHORTCUT = InuUtils.generateId()
        private val TOGGLE_DISGUISE = InuUtils.generateId()
        private val TOGGLE_HIDE_OTHER_ACCOUNTS = InuUtils.generateId()
        private val TOGGLE_HIDE_FOLDERS = InuUtils.generateId()
        private val TOGGLE_HIDE_MY_STORIES = InuUtils.generateId()
        private val TOGGLE_HIDE_STARS = InuUtils.generateId()
        private val TOGGLE_HIDE_GRAM = InuUtils.generateId()
        private val TOGGLE_DISABLE_NOTIFICATIONS = InuUtils.generateId()
        private val TOGGLE_HIDE_SETTINGS = InuUtils.generateId()
    }
}
