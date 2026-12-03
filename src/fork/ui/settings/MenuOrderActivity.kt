package desu.inugram.ui.settings

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import desu.inugram.InuConfig
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.menu.MenuOrderConfig
import desu.inugram.helpers.menu.MenuOrderEntry
import desu.inugram.helpers.menu.MenuOrderItem
// #if PLUGINS
import desu.inugram.helpers.plugins.QuickJs
import desu.inugram.helpers.plugins.ui.ActionKey
import desu.inugram.helpers.plugins.ui.ActionRow
import desu.inugram.helpers.plugins.ui.PluginActions
import desu.inugram.helpers.plugins.ui.PluginIcons
// #endif
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.BuildConfig
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.TextCell
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.RLottieImageView
import org.telegram.ui.Components.Switch
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

abstract class MenuOrderActivity<I : MenuOrderItem> : SettingsPageActivity() {
    protected var entries = getInitialEntries()
    protected val rows = HashMap<I, MenuOrderRow>()
    // #if PLUGINS
    private val pluginRows = HashMap<ActionKey, MenuOrderRow>()
    private var renderedPluginRows = emptyList<ActionRow>()
    // #endif
    private val reorderHandlers = HashMap<Int, (List<UItem>) -> Unit>()

    protected abstract val config: MenuOrderConfig<I>
    protected open val infoStringRes: Int? = null
    protected abstract val headerStringRes: Int
    protected abstract val resetStringRes: Int
    // #if PLUGINS
    protected open val pluginActionKind: Int? = null
    // #endif

    data class SubCell(
        val label: CharSequence,
        val value: CharSequence,
        val note: CharSequence? = null,
        val onClick: (MenuOrderRow) -> Unit,
    )

    protected open fun getInitialEntries(): MutableList<MenuOrderEntry<I>> = config.value.toMutableList()

    protected open fun onEntriesChanged() {}

    protected fun isAvailable(item: I): Boolean = !BuildConfig.INU_PLUGINLESS || item.key != "actions"

    protected open fun isToggleable(item: I): Boolean = true

    /** hides an item from the main section without touching its saved position */
    protected open fun isShown(item: I): Boolean = true

    /** override to attach a long-tap sub-cell to a row (e.g. Reply / Forward long-tap pickers) */
    protected open fun subCell(item: I): SubCell? = null

    /**
     * default flips `enabled`, persists, refreshes the row switch. Override for capacity gating
     * or post-toggle invalidation; call `super` to perform the default flip.
     */
    protected open fun onRowToggle(entry: MenuOrderEntry<I>, row: MenuOrderRow?) {
        val idx = entries.indexOfFirst { it.item == entry.item }
        if (idx < 0) return
        entries[idx] = entries[idx].copy(enabled = !entries[idx].enabled)
        config.value = entries
        row?.setChecked(entries[idx].enabled)
        onEntriesChanged()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun createView(context: Context): View {
        val view = super.createView(context)
        listView.setReorderLongPressEnabled(false)
        listView.listenReorder { id, items -> reorderHandlers[id]?.invoke(items) }
        listView.allowReorder(true)
        // #if PLUGINS
        if (InuConfig.PLUGINS_ENABLED.value) {
            pluginActionKind?.let { kind ->
                PluginActions.renderSettings(kind) { actionRows ->
                    renderedPluginRows = actionRows
                    listView.adapter.update(true)
                }
            }
        }
        // #endif
        return view
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        fillMainSection(items, adapter)
        // #if PLUGINS
        fillPluginSection(items, adapter)
        // #endif
        fillResetSection(items, adapter)
    }

    protected fun fillMainSection(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        infoStringRes?.let { items.add(UItem.asShadow(LocaleController.getString(it))) }
        items.add(UItem.asHeader(LocaleController.getString(headerStringRes)))
        // #if PLUGINS
        val kind = pluginActionKind
        val showActions = kind == null || InuConfig.PLUGINS_ENABLED.value &&
            renderedPluginRows.any { !PluginActions.isPinned(it.key) }
        // #else
        val showActions = false
        // #endif
        val builtIns = entries.filter {
            !it.bottom && isShown(it.item) && (it.item.key != "actions" || showActions)
        }
        // #if PLUGINS
        val pinned = if (kind == null || !InuConfig.PLUGINS_ENABLED.value) {
            emptyList()
        } else {
            PluginActions.orderRows(kind, renderedPluginRows, true)
        }
        // #endif
        openReorderSection(adapter, toBottom = false) { applyMainReorder(it) }
        // #if PLUGINS
        if (kind == null) {
            for (entry in builtIns) items.add(buildRow(entry))
        } else {
            val order = PluginActions.mainOrder(kind, builtIns.map { it.item.key }, pinned.map { it.key })
            for (key in order) {
                if (key.startsWith("b:")) {
                    builtIns.firstOrNull { PluginActions.builtInOrderKey(it.item.key) == key }?.let { items.add(buildRow(it)) }
                } else {
                    pinned.firstOrNull { PluginActions.pluginOrderKey(it.key) == key }?.let { items.add(buildPluginRow(it)) }
                }
            }
        }
        // #else
        for (entry in builtIns) items.add(buildRow(entry))
        // #endif
        adapter.reorderSectionEnd()
    }

    // #if PLUGINS
    protected fun fillPluginSection(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        val kind = pluginActionKind ?: return
        if (!InuConfig.PLUGINS_ENABLED.value) return
        val actionRows = PluginActions.orderRows(kind, renderedPluginRows, false)
        if (actionRows.isEmpty()) return
        items.add(UItem.asShadow(SHADOW_PLUGIN, null))
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuPluginActions)))
        openReorderSection(adapter, toBottom = false) { reordered ->
            PluginActions.setPluginOrder(kind, reordered.mapNotNull { it.`object` as? ActionKey })
        }
        for (row in actionRows) items.add(buildPluginRow(row))
        adapter.reorderSectionEnd()
    }

    // #endif

    protected fun fillResetSection(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        items.add(UItem.asShadow(SHADOW_END, null))
        items.add(
            UItem.asButton(
                BUTTON_RESET,
                R.drawable.msg_reset,
                LocaleController.getString(resetStringRes)
            )
        )
    }

    /** opens a reorder section AND registers its drag dispatch (so the base listener routes it) */
    protected fun openReorderSection(
        adapter: UniversalAdapter,
        toBottom: Boolean,
        handler: ((List<UItem>) -> Unit)? = null,
    ): Int {
        val id = adapter.reorderSectionStart()
        // adapter resets its section list on each rebuild, so id 0 marks a fresh fillItems pass
        if (id == 0) reorderHandlers.clear()
        reorderHandlers[id] = handler ?: { applyReorder(it, toBottom) }
        return id
    }

    /** reorders `entries` to match the dragged UItems of a section */
    @Suppress("UNCHECKED_CAST")
    protected fun applyReorder(items: List<UItem>, toBottom: Boolean) {
        val byItem = entries.associateBy { it.item }
        val reordered = items.mapNotNull { byItem[it.`object` as? I] }
        val visible = entries.filter { it.bottom == toBottom && isAvailable(it.item) }
        if (reordered.size != visible.size) return
        val next = reordered.iterator()
        entries = entries.map { if (it in visible) next.next() else it }.toMutableList()
        config.value = entries
        onEntriesChanged()
    }

    @Suppress("UNCHECKED_CAST")
    private fun applyMainReorder(items: List<UItem>) {
        val reordered = items.mapNotNull { it.`object` as? I }
        // #if PLUGINS
        val showActions = pluginActionKind == null || InuConfig.PLUGINS_ENABLED.value &&
            renderedPluginRows.any { !PluginActions.isPinned(it.key) }
        // #else
        val showActions = false
        // #endif
        val visible = entries.filter {
            !it.bottom && isShown(it.item) && (it.item.key != "actions" || showActions)
        }
        if (reordered.size != visible.size) return
        val byItem = entries.associateBy { it.item }
        val reorderedEntries = reordered.mapNotNull(byItem::get).iterator()
        entries = entries.map {
            if (!it.bottom && it in visible) reorderedEntries.next() else it
        }.toMutableList()
        config.value = entries
        onEntriesChanged()
        // #if PLUGINS
        val kind = pluginActionKind ?: return
        PluginActions.setMainOrder(kind, items.mapNotNull {
            when (val value = it.`object`) {
                is MenuOrderItem -> PluginActions.builtInOrderKey(value.key)
                is ActionKey -> PluginActions.pluginOrderKey(value)
                else -> null
            }
        })
        // #endif
    }

    @SuppressLint("ClickableViewAccessibility")
    protected fun buildRow(entry: MenuOrderEntry<I>, decorate: (MenuOrderRow) -> Unit = {}): UItem {
        val row = rows.getOrPut(entry.item) {
            val newRow = MenuOrderRow(context)
            newRow.bind(entry.item)
            newRow.setOnReorderTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    val holder = listView.findContainingViewHolder(newRow) ?: return@setOnReorderTouchListener false
                    listView.itemTouchHelper.startDrag(holder)
                }
                false
            }
            newRow
        }
        row.setSwitchVisible(isToggleable(entry.item))
        row.setMoveBackButton(null)
        decorate(row)
        row.setChecked(entry.enabled)
        val sub = subCell(entry.item)
        val heightDp = if (sub != null) {
            row.setSubCell(sub.label, sub.value, sub.note)
            row.mainHeightDp + row.subHeightDp
        } else {
            row.clearSubCell()
            row.mainHeightDp
        }
        val uitem = UItem.asCustom(row, heightDp)
        uitem.id = ITEM_BASE + entry.item.ordinal
        uitem.`object` = entry.item
        return uitem
    }

    // #if PLUGINS
    protected fun buildPluginRow(action: ActionRow): UItem {
        val row = pluginRows.getOrPut(action.key) {
            MenuOrderRow(context, PLUGIN_ROW_HEIGHT_DP).apply {
                setOnReorderTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        val holder = listView.findContainingViewHolder(this) ?: return@setOnReorderTouchListener false
                        listView.itemTouchHelper.startDrag(holder)
                    }
                    false
                }
            }
        }
        row.bind(
            action.text,
            action.pluginName,
            action.icon,
            action.owner,
            R.drawable.msg_settings_old,
        )
        row.setSwitchVisible(true)
        row.setChecked(PluginActions.isEnabled(action.key))
        val pinned = PluginActions.isPinned(action.key)
        row.setActionButton(
            if (pinned) R.drawable.msg_unpin else R.drawable.msg_pin,
            LocaleController.getString(if (pinned) R.string.InuUnpinAction else R.string.InuPinAction),
        ) {
            PluginActions.setPinned(action.key, !pinned)
            listView.adapter.update(true)
        }
        row.clearSubCell()
        return UItem.asCustom(row, row.mainHeightDp).also {
            it.id = PluginActions.optionIdFor(action.key)
            it.`object` = action.key
        }
    }

    // #endif

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.id == BUTTON_RESET) {
            config.resetToDefault()
            // #if PLUGINS
            pluginActionKind?.let(PluginActions::resetSettings)
            // #endif
            entries = getInitialEntries()
            onEntriesChanged()
            listView.adapter.update(true)
            return
        }
        // #if PLUGINS
        @Suppress("UNCHECKED_CAST")
        val actionKey = item.`object` as? ActionKey
        if (actionKey != null) {
            if (pluginRows[actionKey]?.isInActionButton(x) == true) return
            PluginActions.setEnabled(actionKey, !PluginActions.isEnabled(actionKey))
            pluginRows[actionKey]?.setChecked(PluginActions.isEnabled(actionKey))
            return
        }
        // #endif
        val key = item.`object` as? I ?: return
        val row = rows[key]
        if (row != null && row.isInSubCell(y)) {
            subCell(key)?.onClick?.invoke(row)
            return
        }
        if (!isToggleable(key)) return
        val entry = entries.firstOrNull { it.item == key } ?: return
        onRowToggle(entry, row)
    }

    companion object {
        private val BUTTON_RESET = InuUtils.generateId()

        // distinct from any null-text shadow elsewhere in the page; DiffUtil aliases identical
        // shadows during structural changes and crashes the animated diff
        private val SHADOW_END = InuUtils.generateId()
        private val SHADOW_PLUGIN = InuUtils.generateId()
        private const val ITEM_BASE = 10000
        private const val PLUGIN_ROW_HEIGHT_DP = 64
    }
}

@SuppressLint("ViewConstructor")
class MenuOrderRow(context: Context, val mainHeightDp: Int = 50) : LinearLayout(context) {
    private val handle: ImageView
    private val icon: RLottieImageView
    private val text: TextView
    private val subtitle: TextView
    private val switch: Switch
    private val moveBackButton: ImageView
    private val main: FrameLayout
    private var sub: TextCell? = null
    private var subWrapper: FrameLayout? = null

    val subHeightDp = 50

    init {
        orientation = VERTICAL
        setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite))
        val rtl = LocaleController.isRTL
        main = FrameLayout(context)
        addView(main, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, mainHeightDp))

        handle = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageResource(R.drawable.list_reorder)
            colorFilter = PorterDuffColorFilter(Theme.getColor(Theme.key_stickers_menu), PorterDuff.Mode.MULTIPLY)
            contentDescription = LocaleController.getString(R.string.FilterReorder)
            isClickable = true
        }
        main.addView(handle, LayoutHelper.createFrame(48, 48f, (if (rtl) Gravity.RIGHT else Gravity.LEFT) or Gravity.CENTER_VERTICAL, 4f, 0f, 4f, 0f))

        icon = RLottieImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            colorFilter = PorterDuffColorFilter(Theme.getColor(Theme.key_windowBackgroundWhiteGrayIcon), PorterDuff.Mode.MULTIPLY)
        }
        main.addView(icon, LayoutHelper.createFrame(24, 24f, (if (rtl) Gravity.RIGHT else Gravity.LEFT) or Gravity.CENTER_VERTICAL, 60f, 0f, 60f, 0f))

        val textBlock = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = if (rtl) Gravity.RIGHT else Gravity.LEFT
        }
        text = TextView(context).apply {
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
            textSize = 16f
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            gravity = if (rtl) Gravity.RIGHT else Gravity.LEFT
        }
        subtitle = TextView(context).apply {
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
            textSize = 13f
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            gravity = if (rtl) Gravity.RIGHT else Gravity.LEFT
            visibility = View.GONE
        }
        textBlock.addView(text, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
        textBlock.addView(subtitle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
        main.addView(
            textBlock,
            LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT,
                LayoutHelper.WRAP_CONTENT.toFloat(),
                (if (rtl) Gravity.RIGHT else Gravity.LEFT) or Gravity.CENTER_VERTICAL,
                if (rtl) 116f else 96f,
                0f,
                if (rtl) 96f else 116f,
                0f
            )
        )

        switch = Switch(context).apply {
            setColors(Theme.key_switchTrack, Theme.key_switchTrackChecked, Theme.key_windowBackgroundWhite, Theme.key_windowBackgroundWhite)
        }
        main.addView(
            switch,
            // 24dp tall so the MD3 switch track (~22dp) fits without clipping
            LayoutHelper.createFrame(37, 24f, (if (rtl) Gravity.LEFT else Gravity.RIGHT) or Gravity.CENTER_VERTICAL, 22f, 0f, 22f, 0f)
        )

        moveBackButton = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageResource(R.drawable.msg_go_up)
            colorFilter = PorterDuffColorFilter(Theme.getColor(Theme.key_windowBackgroundWhiteGrayIcon), PorterDuff.Mode.MULTIPLY)
            background = Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector), Theme.RIPPLE_MASK_CIRCLE_20DP)
            contentDescription = LocaleController.getString(R.string.InuMenuMoveFromBottomRow)
            visibility = View.GONE
        }
        main.addView(
            moveBackButton,
            LayoutHelper.createFrame(36, 36f, (if (rtl) Gravity.LEFT else Gravity.RIGHT) or Gravity.CENTER_VERTICAL, 16f, 0f, 16f, 0f)
        )
    }

    fun bind(item: MenuOrderItem) {
        // #if PLUGINS
        PluginIcons.clearIcon(icon)
        // #endif
        icon.setImageResource(item.iconRes)
        text.text = LocaleController.getString(item.labelRes)
        subtitle.visibility = View.GONE
    }

    fun bind(label: CharSequence, appIcon: Drawable?, fallbackIcon: Int) {
        // #if PLUGINS
        PluginIcons.clearIcon(icon)
        // #endif
        if (appIcon != null) {
            icon.colorFilter = null
            icon.scaleType = ImageView.ScaleType.FIT_CENTER
            icon.setImageDrawable(appIcon)
        } else {
            icon.colorFilter = PorterDuffColorFilter(Theme.getColor(Theme.key_windowBackgroundWhiteGrayIcon), PorterDuff.Mode.MULTIPLY)
            icon.scaleType = ImageView.ScaleType.CENTER
            icon.setImageResource(fallbackIcon)
        }
        text.text = label
        subtitle.visibility = View.GONE
    }

    // #if PLUGINS
    fun bind(label: CharSequence, subtitle: CharSequence, iconSpec: String?, owner: QuickJs, fallbackIcon: Int) {
        if (!PluginIcons.setIcon(icon, iconSpec, owner)) icon.setImageResource(fallbackIcon)
        text.text = label
        this.subtitle.text = subtitle
        this.subtitle.visibility = View.VISIBLE
    }

    // #endif

    fun setChecked(checked: Boolean) {
        switch.setChecked(checked, isAttachedToWindow)
    }

    fun setSwitchVisible(visible: Boolean) {
        switch.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun setMoveBackButton(onClick: (() -> Unit)?) {
        if (onClick == null) {
            moveBackButton.visibility = View.GONE
            moveBackButton.setOnClickListener(null)
            moveBackButton.isClickable = false
            switch.translationX = 0f
        } else {
            moveBackButton.visibility = View.VISIBLE
            moveBackButton.setOnClickListener { onClick() }
        }
    }

    fun setActionButton(iconRes: Int, description: CharSequence, onClick: () -> Unit) {
        moveBackButton.setImageResource(iconRes)
        moveBackButton.contentDescription = description
        moveBackButton.visibility = View.VISIBLE
        moveBackButton.setOnClickListener { onClick() }
        switch.translationX = AndroidUtilities.dpf2(if (LocaleController.isRTL) 44f else -44f)
    }

    fun setOnReorderTouchListener(listener: View.OnTouchListener) {
        handle.setOnTouchListener(listener)
    }

    fun setSubCell(label: CharSequence, value: CharSequence, note: CharSequence? = null): TextCell {
        val cell = sub ?: TextCell(context).also {
            sub = it
            it.setPrioritizeTitleOverValue(true)
            val wrapper = FrameLayout(context).apply {
                setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite))
                setPadding(AndroidUtilities.dp(SUB_LEFT_OFFSET_DP.toFloat()), 0, 0, 0)
                addView(it, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat()))
            }
            subWrapper = wrapper
            addView(wrapper, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, subHeightDp))
        }
        val rowWidth = width.takeIf { it > 0 }
            ?: AndroidUtilities.dp((resources.configuration.screenWidthDp - 24).toFloat())
        val fitsInline = cell.textView.paint.measureText(label.toString()) +
            cell.valueTextView.paint.measureText(value.toString()) <=
            rowWidth - AndroidUtilities.dp((SUB_LEFT_OFFSET_DP + 103 + cell.leftPadding).toFloat())
        if (fitsInline) {
            cell.setTextAndValue(label, value, false, false)
            cell.setSubtitle(note)
        } else {
            cell.setText(label, false)
            cell.setSubtitle(SpannableStringBuilder(value).apply {
                setSpan(
                    ForegroundColorSpan(Theme.getColor(Theme.key_windowBackgroundWhiteValueText)),
                    0,
                    length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
                if (!note.isNullOrEmpty()) {
                    append(" · ")
                    val start = length
                    append(note)
                    setSpan(
                        ForegroundColorSpan(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText)),
                        start,
                        length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
            })
        }
        return cell
    }

    fun clearSubCell() {
        subWrapper?.let { removeView(it) }
        subWrapper = null
        sub = null
    }

    fun getSubAnchor(): View? = subWrapper

    fun isInSubCell(y: Float): Boolean = sub != null && y >= AndroidUtilities.dp(mainHeightDp.toFloat())

    fun isInActionButton(x: Float): Boolean =
        moveBackButton.visibility == View.VISIBLE &&
            x >= moveBackButton.left && x <= moveBackButton.right

    companion object {
        private const val SUB_LEFT_OFFSET_DP = 40
    }
}
