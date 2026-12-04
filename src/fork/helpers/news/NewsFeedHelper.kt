package desu.inugram.helpers.news

import org.telegram.messenger.MessageObject
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.tl.TL_feed
import java.util.IdentityHashMap

object NewsFeedHelper {
    @JvmStatic
    fun buildMessageObjects(account: Int, response: TLObject?): Map<TLRPC.Message, MessageObject>? = when (response) {
        is TL_feed.ForYouFeed -> {
            val messages = ArrayList<TLRPC.Message>()
            for (item in response.items) {
                when (item) {
                    is TL_feed.TL_feedItemMessage -> item.message?.let(messages::add)
                    is TL_feed.TL_feedItemMessageGroup -> item.messages?.let(messages::addAll)
                }
            }
            buildMessageObjects(account, messages, response.users, response.chats)
        }

        is TL_feed.TL_feedMessages -> buildMessageObjects(account, response.messages, response.users, response.chats)
        else -> null
    }

    @JvmStatic
    fun buildMessageObjects(
        account: Int,
        messages: List<TLRPC.Message?>,
        users: List<TLRPC.User>,
        chats: List<TLRPC.Chat>,
    ): Map<TLRPC.Message, MessageObject> {
        val usersById = users.associateByTo(HashMap()) { it.id }
        val chatsById = chats.associateByTo(HashMap()) { it.id }
        val out = IdentityHashMap<TLRPC.Message, MessageObject>(messages.size)
        for (message in messages) {
            if (message == null || message is TLRPC.TL_messageEmpty || message.peer_id == null) continue
            out[message] = MessageObject(account, message, usersById, chatsById, false, false)
        }
        return out
    }
}
