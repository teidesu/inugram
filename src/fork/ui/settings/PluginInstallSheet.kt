package desu.inugram.ui.settings

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.View.MeasureSpec
import android.widget.LinearLayout
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.RecyclerView
import desu.inugram.core.plugins.PluginAsset
import desu.inugram.core.plugins.PluginManifest
import desu.inugram.core.plugins.SourceObfuscation
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.LocaleHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.TextCell
import org.telegram.ui.Components.BottomSheetWithRecyclerListView
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.RecyclerListView
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

/**
 * The confirmation shown before a plugin is written to disk: what it is, what it may do once it
 * runs, and how to read its code first. Deliberately the same rows as [PluginInfoActivity] - a user
 * who installs one and inspects it later should be looking at the same page.
 *
 * Installing is gated on having *seen* the permissions: while the list still has something below
 * the fold, the confirm button scrolls instead of installing.
 *
 * A non-null [previous] makes it the confirmation for updating that installed plugin instead, which
 * asks a narrower question: the permission list becomes only what the new source asks for *beyond*
 * what is already granted, and there is no "enable after installing" - an update keeps the switch
 * the user left it on.
 */
class PluginInstallSheet(
    context: Context,
    fragment: BaseFragment,
    manifest: PluginManifest,
    source: String,
    assets: List<PluginAsset>,
    obfuscation: SourceObfuscation?,
    previous: PluginManifest? = null,
    onInstall: (enable: Boolean) -> Unit,
) : BottomSheetWithRecyclerListView(
    context, fragment, Params.Builder().edgeToEdge(EdgeToEdge.V2).actionBarType(ActionBarType.SLIDING).build(),
) {
    private class Content(
        val manifest: PluginManifest,
        val source: String,
        val assets: List<PluginAsset>,
        val obfuscation: SourceObfuscation?,
        val fragment: BaseFragment,
        val previous: PluginManifest?,
    )

    /**
     * everything the rows read, in one nullable field: [UniversalAdapter] fills from its own
     * constructor, which runs from `super()` - before any field of this class is assigned. That
     * first pass builds nothing, and `init` fills again once there is something to build.
     */
    private val content: Content? = Content(manifest, source, assets, obfuscation, fragment, previous)

    private lateinit var adapter: UniversalAdapter
    private var header: PluginInfoHeaderView? = null
    private var obfuscationBanner: WarningBanner? = null
    private var enableRow: TextCell? = null
    private val grantRows = HashMap<Int, GrantRowView>()
    private var enableNow = true
    private var showKeptGrants = false

    private val buttons: SheetButtonsView
    private var seenEnd = false

    init {
        ignoreTouchActionBar = false
        headerMoveTop = dp(12f)
        actionBar.setTitle(getTitle())
        setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray))

        recyclerListView.setPadding(backgroundPaddingLeft, 0, backgroundPaddingLeft, dp(76f))
        recyclerListView.setSections()
        recyclerListView.clipToPadding = false
        recyclerListView.setOnItemClickListener { _, position -> onItemClick(position - 1) }
        recyclerListView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = checkScrolledToEnd()
        })

        val cancel = createSheetButton(
            context,
            LocaleController.getString(R.string.Cancel),
            background = Theme.createSimpleSelectorRoundRectDrawable(
                dp(24f), 0, Theme.getColor(Theme.key_dialogButtonSelector),
            ),
            textColor = Theme.getColor(Theme.key_dialogTextBlack),
            bold = false,
        ) {
            dismiss()
        }
        val install = createSheetButton(
            context,
            LocaleController.getString(if (previous != null) R.string.InuPluginUpdate else R.string.InuPluginInstall),
            background = Theme.AdaptiveRipple.filledRectByKey(Theme.key_featuredStickers_addButton, 24f),
            textColor = Theme.getColor(Theme.key_featuredStickers_buttonText),
            bold = true,
        ) {
            if (!seenEnd) {
                scrollAhead()
                return@createSheetButton
            }
            dismiss()
            onInstall(enableNow)
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(cancel, LinearLayout.LayoutParams(0, LayoutHelper.MATCH_PARENT, 1f).apply { marginEnd = dp(8f) })
            addView(install, LinearLayout.LayoutParams(0, LayoutHelper.MATCH_PARENT, 1f))
        }
        buttons = SheetButtonsView(context)
        buttons.addView(
            row,
            LayoutHelper.createFrameMarginPx(
                LayoutHelper.MATCH_PARENT, 48f, Gravity.BOTTOM,
                dp(12f) + backgroundPaddingLeft, 0,
                dp(12f) + backgroundPaddingLeft,
                dp(12f),
            ),
        )
        containerView.addView(
            buttons,
            LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.BOTTOM),
        )
        recyclerListView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> checkScrolledToEnd() }

        adapter.update(false)
    }

    /**
     * takes the whole height the sheet is offered, instead of only as much as the list fills.
     *
     * `BottomSheet` measures its container `AT_MOST` and lays it out against the bottom edge, so a
     * container that wraps sits lower the less it holds - and rises the moment its content outgrows
     * the screen, carrying the entire sheet with it. Revealing the granted permissions crosses
     * exactly that threshold. Its layout params say `MATCH_PARENT` already and are ignored: the
     * container is measured by hand, and a minimum height is what that measurement still honours.
     *
     * Full height is what this sheet wants regardless - where it *rests* is the padding item's job,
     * and that is a fixed fraction of the screen, so it rests in one place however long the list is.
     */
    override fun onPreMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onPreMeasure(widthMeasureSpec, heightMeasureSpec)
        containerView.minimumHeight = MeasureSpec.getSize(heightMeasureSpec)    }

    override fun getTitle(): CharSequence = LocaleController.getString(
        if (content?.previous != null) R.string.InuPluginUpdateTitle else R.string.InuPluginInstallTitle,
    )

    override fun onApplyWindowInsetsToRoot(v: View, insets: WindowInsetsCompat): WindowInsetsCompat {
        val bars = AndroidUtilities.getDefaultWindowInsets(insets, false)
        recyclerListView.setPadding(bars.left + backgroundPaddingLeft, 0, bars.right + backgroundPaddingLeft, dp(76f) + bars.bottom)
        buttons.setPadding(bars.left, buttons.paddingTop, bars.right, bars.bottom)
        return WindowInsetsCompat.CONSUMED
    }

    override fun createAdapter(listView: RecyclerListView): RecyclerListView.SelectionAdapter {
        adapter = UniversalAdapter(recyclerListView, context, currentAccount, 0, false, this::fillItems, resourcesProvider)
        adapter.setApplyBackground(false)
        return adapter
    }

    /** one viewport short of a full page, so the row that was under the strip stays in sight */
    private fun scrollAhead() {
        recyclerListView.smoothScrollBy(0, (recyclerListView.height * 0.7f).toInt())
    }

    private fun checkScrolledToEnd() {
        val atEnd = !recyclerListView.canScrollVertically(1)
        if (atEnd) seenEnd = true
        buttons.setCovering(!atEnd)
    }

    private fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        val content = this.content ?: return
        val manifest = content.manifest

        items.add(UItem.asSpace(SPACE_TOP, dp(10f)))
        // bound once, at creation: [fillItems] re-runs on every update, and re-binding the header
        // restarts the icon load, which flashes the placeholder. None of it depends on sheet state
        val openUsername = { username: String ->
            dismiss()
            MessagesController.getInstance(currentAccount).openByUserName(username, content.fragment, 0)
        }
        val headerView = header ?: PluginInfoHeaderView(context).also {
            header = it
            it.onAuthorClick = openUsername
            it.bind(manifest, null, content.previous?.version)
        }
        items.add(UItem.asCustom(HEADER, headerView))
        val description = manifest.description(LocaleController.getInstance().currentLocaleInfo?.langCode)
        items.add(UItem.asShadow(description?.let { formatPluginDescription(it, openUsername) }))

        content.obfuscation?.let { kind ->
            val banner = obfuscationBanner ?: WarningBanner(context).also { banner ->
                obfuscationBanner = banner
                banner.setObfuscation(kind)
            }
            items.add(UItem.asCustomShadow(OBFUSCATION_BANNER, banner))
        }

        if (content.previous == null) {
            fillPermissions(items, manifest)
        } else {
            fillPermissionChanges(items, manifest, content.previous)
        }

        if (content.previous == null) {
            val enable = enableRow ?: TextCell(context, 23, false, true, resourcesProvider).also { cell ->
                enableRow = cell
                cell.background = Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector), Theme.RIPPLE_MASK_ALL)
                cell.setOnClickListener {
                    enableNow = !enableNow
                    cell.setChecked(enableNow)
                }
            }
            enable.setTextAndCheckAndIcon(
                LocaleController.getString(R.string.InuPluginInstallEnable),
                enableNow,
                R.drawable.msg2_animations,
                false,
            )
            items.add(UItem.asCustom(TOGGLE_ENABLE, enable))
        }
        if (content.assets.isNotEmpty()) {
            items.add(
                UItem.asButton(
                    BUTTON_ASSETS,
                    R.drawable.msg_media,
                    LocaleController.getString(R.string.InuPluginAssets),
                    PluginAssetsSheet.describeAssets(content.assets),
                ),
            )
        }
        items.add(UItem.asButton(BUTTON_SOURCE, R.drawable.inu_tabler_code, LocaleController.getString(R.string.InuPluginsViewSource)))
        items.add(UItem.asShadow(null))
    }

    private fun fillPermissions(items: ArrayList<UItem>, manifest: PluginManifest) {
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuPluginsPermissions)))
        val grants = sortedGrants(manifest.grants)
        if (grants.isEmpty()) {
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuPluginsPermissionsNone)))
            return
        }
        addGrantRows(items, grants, GRANT_BASE)
        items.add(UItem.asShadow(null))
    }

    /**
     * an update asks a narrower question than an install: what changes. What does not is behind a
     * button, so a user who wants to re-read it can, without the unchanged list being the thing
     * they learn to click through.
     */
    private fun fillPermissionChanges(items: ArrayList<UItem>, manifest: PluginManifest, previous: PluginManifest) {
        val added = findGrantsBeyond(previous.grants, manifest.grants)
        val dropped = findGrantsBeyond(manifest.grants, previous.grants)
        val kept = findGrantsKept(previous.grants, manifest.grants)

        if (added.isNotEmpty()) {
            items.add(UItem.asHeader(LocaleController.getString(R.string.InuPluginUpdatePermissions)))
            addGrantRows(items, added, GRANT_BASE)
            items.add(UItem.asShadow(null))
        }
        if (dropped.isNotEmpty()) {
            items.add(UItem.asHeader(LocaleController.getString(R.string.InuPluginUpdatePermissionsDropped)))
            addGrantRows(items, dropped, DROPPED_GRANT_BASE, dropped = true)
            items.add(UItem.asShadow(null))
        }
        // a header renders as a card row of its own, so one is emitted only where rows follow it.
        // with nothing to report, the note is what the section below is a footer of instead
        val unchanged = added.isEmpty() && dropped.isEmpty()
        val note = if (unchanged) LocaleController.getString(R.string.InuPluginUpdatePermissionsNone) else null
        if (kept.isEmpty()) {
            if (note != null) items.add(UItem.asShadow(note))
            return
        }
        if (!showKeptGrants) {
            items.add(
                UItem.asButton(
                    BUTTON_KEPT_GRANTS,
                    R.drawable.msg_message,
                    LocaleHelper.formatPluralString(R.plurals.InuPluginUpdatePermissionsKept, kept.size),
                ),
            )
            items.add(UItem.asShadow(note))
            return
        }
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuPluginUpdatePermissionsKeptTitle)))
        addGrantRows(items, kept, KEPT_GRANT_BASE)
        items.add(UItem.asShadow(note))
    }

    /** [baseId] separates the caches as well as the item ids: one row view cannot be in two lists at once */
    private fun addGrantRows(
        items: ArrayList<UItem>,
        grants: List<Pair<String, List<String>?>>,
        baseId: Int,
        dropped: Boolean = false,
    ) {
        grants.forEachIndexed { i, (name, scopes) ->
            val row = grantRows.getOrPut(baseId + i) { GrantRowView(context) }
            row.bind(name, scopes, divider = i != grants.lastIndex, dropped = dropped)
            items.add(UItem.asCustom(baseId + i, row))
        }
    }

    private fun onItemClick(position: Int) {
        val content = this.content ?: return
        val item = adapter.getItem(position) ?: return
        when (item.id) {
            BUTTON_ASSETS -> PluginAssetsSheet(context, content.source, content.assets).show()
            BUTTON_SOURCE -> PluginTextSheet.createForSource(context, content.manifest.name, content.source).show()
            // nothing here moves what is already on screen: the rows land below the fold, where
            // the list was not scrollable before, and neither the scroll offset nor the sheet's top
            // edge is a function of how much content is under them
            BUTTON_KEPT_GRANTS -> {
                showKeptGrants = true
                adapter.update(true)
            }
        }
    }

    companion object {
        private val HEADER = InuUtils.generateId()
        private val OBFUSCATION_BANNER = InuUtils.generateId()
        private val SPACE_TOP = InuUtils.generateId()
        private val TOGGLE_ENABLE = InuUtils.generateId()
        private val BUTTON_ASSETS = InuUtils.generateId()
        private val BUTTON_SOURCE = InuUtils.generateId()
        private val BUTTON_KEPT_GRANTS = InuUtils.generateId()
        private const val GRANT_BASE = 20000
        private const val DROPPED_GRANT_BASE = 21000
        private const val KEPT_GRANT_BASE = 22000
    }
}
