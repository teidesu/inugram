package desu.inugram.helpers.chat

import desu.inugram.InuConfig
import org.telegram.messenger.ChatObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.SharedConfig

object CompactModeHelper {
    @JvmStatic
    fun isCompactMode(account: Int, dialogId: Long): Boolean {
        if (SharedConfig.bubblesForced > 0) return false
        if (SharedConfig.compactMode) return true
        if (dialogId == 0L) return false
        if (dialogId > 0) return InuConfig.COMPACT_MODE_DMS.value
        val channels = InuConfig.COMPACT_MODE_CHANNELS.value
        val groups = InuConfig.COMPACT_MODE_GROUPS.value
        if (channels == groups) return channels
        val chat = MessagesController.getInstance(account).getChat(-dialogId) ?: return false
        return if (ChatObject.isChannelAndNotMegaGroup(chat)) channels else groups
    }
}
