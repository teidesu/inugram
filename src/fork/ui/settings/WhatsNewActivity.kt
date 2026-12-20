package desu.inugram.ui.settings

import android.content.Context
import android.view.View
import desu.inugram.InuConfig
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.update.UpdateHelper
import desu.inugram.ui.ChangelogView
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.ActionBarMenuSubItem
import org.telegram.ui.Cells.TextCheckCell
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class WhatsNewActivity : SettingsPageActivity() {
    private var releaseViews: List<ChangelogView>? = null
    private var failed = false
    private var showTranslation = false
    private var translateItem: ActionBarMenuSubItem? = null

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuWhatsNew)

    override fun onFragmentCreate(): Boolean {
        UpdateHelper.markWhatsNewSeen()
        return super.onFragmentCreate()
    }

    override fun createView(context: Context): View {
        releaseViews = null
        failed = false
        UpdateHelper.loadReleases(20) { releases ->
            failed = releases == null
            releaseViews = releases?.map { release ->
                ChangelogView(context, currentAccount, release.changelog, ::onTranslationFailed)
                    .also { it.showTranslation = showTranslation }
            }
            listView?.adapter?.update(true)
        }
        return super.createView(context).also {
            if (ChangelogView.canTranslate()) addTranslateMenu()
        }
    }

    private fun addTranslateMenu() {
        val otherItem = simpleActionBar.createMenu().addItem(0, R.drawable.ic_ab_other)
        otherItem.contentDescription = LocaleController.getString(R.string.AccDescrMoreOptions)
        translateItem = otherItem.addSubItem(MENU_TRANSLATE, 0, null)
        setShowTranslation(showTranslation)
        simpleActionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                when (id) {
                    -1 -> finishFragment()
                    MENU_TRANSLATE -> setShowTranslation(!showTranslation)
                }
            }
        })
    }

    private fun setShowTranslation(show: Boolean) {
        showTranslation = show
        translateItem?.setTextAndIcon(
            LocaleController.getString(if (show) R.string.InuInstantViewShowOriginal else R.string.TranslateMessage),
            if (show) R.drawable.msg_reset else R.drawable.msg_translate,
        )
        releaseViews?.forEach { it.showTranslation = show }
    }

    private fun onTranslationFailed() {
        if (!showTranslation) return
        setShowTranslation(false)
        BulletinFactory.of(this)
            .createErrorBulletin(LocaleController.getString(R.string.TranslationFailedAlert1))
            .show()
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        items.add(
            UItem.asCheck(
                TOGGLE_SHOW_ON_UPDATE,
                LocaleController.getString(R.string.InuWhatsNewOnUpdate),
            ).setChecked(InuConfig.WHATS_NEW_ON_UPDATE.value)
        )
        items.add(UItem.asShadow(null))

        val views = releaseViews
        if (views == null) {
            items.add(UItem.asShadow(LocaleController.getString(if (failed) R.string.ErrorOccurred else R.string.Loading)))
            return
        }
        for (view in views) {
            items.add(UItem.asCustom(view))
            items.add(UItem.asShadow(null))
        }
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.id == TOGGLE_SHOW_ON_UPDATE) {
            (view as? TextCheckCell)?.isChecked = InuConfig.WHATS_NEW_ON_UPDATE.toggle()
        }
    }

    companion object {
        private val TOGGLE_SHOW_ON_UPDATE = InuUtils.generateId()
        private const val MENU_TRANSLATE = 1
    }
}
