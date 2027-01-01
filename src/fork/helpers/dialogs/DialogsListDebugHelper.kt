package desu.inugram.helpers.dialogs

import androidx.recyclerview.widget.RecyclerView
import desu.inugram.helpers.DebugLogUtils
import org.telegram.messenger.FileLog
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserConfig
import org.telegram.tlgen.TLGen_Dialog
import org.telegram.ui.Adapters.DialogsAdapter
import org.telegram.ui.Cells.DialogCell
import java.util.WeakHashMap

object DialogsListDebugHelper {
    private const val HEAD_SIZE = 4
    private const val HEAD_SCAN_LIMIT = 30
    private val lastVisibleRows = WeakHashMap<RecyclerView, String>()

    @JvmStatic
    fun isEnabled(): Boolean = DebugLogUtils.isEnabled()

    private fun describe(filter: MessagesController.DialogFilter?): String =
        if (filter == null) "null" else "${filter.id}:${filter.name}"

    private fun describeSlots(account: Int): String =
        MessagesController.getInstance(account).selectedDialogFilter.joinToString(",", "[", "]") { describe(it) }

    private fun describe(dialogId: Long, account: Int, entry: DialogEntriesHelper.Entry?): String {
        val sb = StringBuilder().append(dialogId)
        val cellAccount = entry?.account ?: account
        if (entry != null) sb.append("@").append(cellAccount)
        if (dialogId != 0L && dialogId == UserConfig.getInstance(cellAccount).clientUserId) sb.append("(self)")
        return sb.toString()
    }

    @JvmStatic
    fun describeHead(adapter: DialogsAdapter, account: Int): String {
        val sb = StringBuilder("[")
        var count = 0
        var i = 0
        while (i < HEAD_SCAN_LIMIT && count < HEAD_SIZE) {
            val dialog = adapter.getItem(i++) as? TLGen_Dialog ?: continue
            if (count++ > 0) sb.append(',')
            sb.append(describe(dialog.id, account, dialog as? DialogEntriesHelper.Entry))
            if (dialog.pinned) sb.append("*")
        }
        return sb.append(']').toString()
    }

    @JvmStatic
    fun onSelectDialogFilter(account: Int, filter: MessagesController.DialogFilter?, slot: Int) {
        if (!isEnabled()) return
        FileLog.d("InuDl selectFilter acc=$account slot=$slot filter=${describe(filter)} slotsBefore=${describeSlots(account)} from ${DebugLogUtils.getCaller()}")
    }

    @JvmStatic
    fun onSwitchToSelectedMode(account: Int, page: Int, selectedType: Int, dialogsType: Int, adapter: DialogsAdapter, animated: Boolean) {
        if (!isEnabled()) return
        FileLog.d("InuDl switchMode acc=$account page=$page selectedType=$selectedType dialogsType=$dialogsType animated=$animated slots=${describeSlots(account)} head=${describeHead(adapter, account)}")
    }

    @JvmStatic
    fun onListUpdated(adapter: DialogsAdapter, account: Int, kind: String, oldHead: String?) {
        if (!isEnabled()) return
        FileLog.d("InuDl $kind acc=$account dialogsType=${adapter.dialogsType} slots=${describeSlots(account)} old=$oldHead new=${describeHead(adapter, account)}")
    }

    @JvmStatic
    fun onListLayout(list: RecyclerView, account: Int, dialogsType: Int) {
        if (!isEnabled()) return
        val adapter = list.adapter as? DialogsAdapter ?: return
        val cells = (0 until list.childCount).mapNotNull { list.getChildAt(it) as? DialogCell }.sortedBy { it.top }.take(HEAD_SIZE)
        val sb = StringBuilder()
        for (cell in cells) {
            val position = list.getChildAdapterPosition(cell)
            val entry = cell.inu_getEntry()
            if (sb.isNotEmpty()) sb.append(',')
            sb.append(position).append(':').append(describe(cell.dialogId, account, entry))
            if (position == RecyclerView.NO_POSITION) continue
            val itemId = (adapter.getItem(position) as? TLGen_Dialog)?.id
            if (itemId != cell.dialogId) sb.append("!=").append(itemId)
        }
        val rows = sb.toString()
        if (lastVisibleRows.put(list, rows) == rows) return
        FileLog.d("InuDl visible acc=$account dialogsType=$dialogsType adapterType=${adapter.dialogsType} slots=${describeSlots(account)} rows=[$rows]")
    }
}
