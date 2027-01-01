package desu.inugram.helpers.news

import android.os.Bundle
import android.view.ViewGroup
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.messenger.MessageObject
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.tlgen.TLGen_Chat
import org.telegram.tlgen.TLGen_FeedItem_feedItemMessage
import org.telegram.tlgen.TLGen_FeedItem_feedItemMessageGroup
import org.telegram.tlgen.TLGen_MessageReactions
import org.telegram.tlgen.TLGen_User
import org.telegram.tlgen.TLGen_feed_FeedMessages_feedMessages
import org.telegram.tlgen.TLGen_feed_ForYouFeed
import org.telegram.tlgen.TLGen_messages_DiscussionMessage
import org.telegram.tlgen.TLGen_messages_Messages
import org.telegram.tlgen.TLMethod_messages_getDiscussionMessage
import org.telegram.tlgen.TLMethod_messages_getReplies
import org.telegram.ui.AccountFrozenAlert
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Cells.FeedItemCell
import org.telegram.ui.Components.Reactions.ReactionsLayoutInBubble
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import java.util.IdentityHashMap

object NewsFeedHelper {
    @JvmStatic
    fun buildMessageObjects(account: Int, response: TLObject?): Map<TLRPC.Message, MessageObject>? = when (response) {
        is TLGen_feed_ForYouFeed -> {
            val messages = ArrayList<TLRPC.Message>()
            for (item in response.items) {
                when (item) {
                    is TLGen_FeedItem_feedItemMessage -> item.message?.let(messages::add)
                    is TLGen_FeedItem_feedItemMessageGroup -> item.messages?.let(messages::addAll)
                }
            }
            buildMessageObjects(account, messages, response.users, response.chats)
        }

        is TLGen_feed_FeedMessages_feedMessages -> buildMessageObjects(account, response.messages, response.users, response.chats)
        else -> null
    }

    @JvmStatic
    fun buildMessageObjects(
        account: Int,
        messages: List<TLRPC.Message?>,
        users: List<TLGen_User>,
        chats: List<TLGen_Chat>,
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

    /** @return false when the reaction can't be sent from the feed (a paid one) */
    @JvmStatic
    fun sendReaction(fragment: BaseFragment, cell: FeedItemCell, message: MessageObject, reaction: TLRPC.ReactionCount): Boolean {
        val visible = ReactionsLayoutInBubble.VisibleReaction.fromTL(reaction.reaction)
        if (visible.isStar) return false
        if (fragment.messagesController.isFrozen) {
            AccountFrozenAlert.show(fragment.currentAccount)
            return true
        }
        val added = message.selectReaction(visible, false, false)
        cell.inu_footer.update()
        if (added) cell.inu_footer.reactions.animateReaction(visible)
        fragment.sendMessagesHelper.sendReaction(message, ArrayList(message.choosenReactions), if (added) visible else null, false, false, fragment, null)
        return true
    }

    @JvmStatic
    fun openComments(fragment: BaseFragment, cell: FeedItemCell, message: MessageObject) {
        val footer = cell.inu_footer
        if (footer.isCommentsLoading) return
        val controller = fragment.messagesController
        val chat = controller.getChat(-message.dialogId) ?: return
        val maxReadId = message.messageOwner.replies?.read_max_id ?: -1
        footer.setCommentsLoading(message)
        val fail: (String?) -> Unit = { error ->
            footer.setCommentsLoading(null)
            if (error == "CHANNEL_PRIVATE") {
                MessagesController.showCantOpenAlert(fragment, LocaleController.getString(R.string.ChannelCantOpenBannedByAdmin))
            } else {
                BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.ChannelPostDeleted)).show()
            }
        }
        val req = TLMethod_messages_getDiscussionMessage().apply {
            peer = MessagesController.getInputPeer(chat)
            msg_id = message.id
        }
        val requestId = fragment.connectionsManager.sendRequest(req) { response, _ ->
            AndroidUtilities.runOnUIThread {
                val discussion = response as? TLGen_messages_DiscussionMessage
                val thread = discussion?.messages.orEmpty().filter { it !is TLRPC.TL_messageEmpty }
                if (discussion == null || thread.isEmpty()) return@runOnUIThread fail(null)
                controller.putUsers(discussion.users, false)
                controller.putChats(discussion.chats, false)
                val repliesReq = TLMethod_messages_getReplies().apply {
                    peer = controller.getInputPeer(thread[0].peer_id)
                    msg_id = thread[0].id
                    limit = 30
                    offset_id = if (maxReadId == 0) 1 else maxReadId
                    add_offset = -limit + 10
                }
                val repliesId = fragment.connectionsManager.sendRequest(repliesReq) { response2, error2 ->
                    AndroidUtilities.runOnUIThread {
                        if (response2 == null && error2?.text == "CHANNEL_PRIVATE") return@runOnUIThread fail(error2.text)
                        var history = response2 as? TLGen_messages_Messages
                        if (history != null) {
                            val replyTo = history.messages.firstOrNull()?.reply_to
                            val replyId = if (replyTo == null) 0 else if (replyTo.reply_to_top_id != 0) replyTo.reply_to_top_id else replyTo.reply_to_msg_id
                            val stale = maxReadId != 1 && maxReadId != 0 && maxReadId != discussion.read_inbox_max_id
                            if (stale || history.messages.isNotEmpty() && replyId != thread.last().id) history = null
                        }
                        openLoadedComments(fragment, footer, message, chat, req.msg_id, discussion, thread, history, maxReadId)
                    }
                }
                fragment.connectionsManager.bindRequestToGuid(repliesId, fragment.classGuid)
            }
        }
        fragment.connectionsManager.bindRequestToGuid(requestId, fragment.classGuid)
    }

    private fun openLoadedComments(
        fragment: BaseFragment,
        footer: FeedPostFooter,
        message: MessageObject,
        chat: TLGen_Chat,
        threadMessageId: Int,
        discussion: TLGen_messages_DiscussionMessage,
        thread: List<TLRPC.Message>,
        history: TLGen_messages_Messages?,
        maxReadId: Int,
    ) {
        val threadMessages = ArrayList(thread.map {
            it.isThreadMessage = true
            MessageObject(fragment.currentAccount, it, true, true)
        })
        fragment.messagesStorage.loadMessageAttachPaths(threadMessages) {
            val dialogId = threadMessages[0].dialogId
            val comments = ChatActivity(Bundle().apply {
                putLong("chat_id", -dialogId)
                putInt("message_id", maxOf(1, discussion.read_inbox_max_id))
                putInt("unread_count", discussion.unread_count)
                putBoolean("historyPreloaded", history != null)
            })
            comments.setThreadMessages(threadMessages, chat, threadMessageId, discussion.read_inbox_max_id, discussion.read_outbox_max_id, null)
            val threadOwner = comments.threadMessage.messageOwner
            if (message.messageOwner.replies != null && threadOwner.replies != null) {
                message.messageOwner.replies.replies = threadOwner.replies.replies
            }
            if (message.messageOwner.reactions != null) threadOwner.reactions = message.messageOwner.reactions
            val open = {
                footer.setCommentsLoading(null)
                if (!fragment.isFinished && fragment.parentActivity != null) fragment.presentFragment(comments)
            }
            if (history == null) return@loadMessageAttachPaths open()
            val firstUnreadId = history.messages.lastOrNull { it.id > maxReadId && !it.out }?.id ?: 0
            val center = NotificationCenter.getInstance(fragment.currentAccount)
            val observer = object : NotificationCenter.NotificationCenterDelegate {
                override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
                    if (id != NotificationCenter.messagesDidLoad || args[10] as Int != comments.classGuid) return
                    center.removeObserver(this, NotificationCenter.messagesDidLoad)
                    open()
                    AndroidUtilities.runOnUIThread({ comments.didReceivedNotification(id, account, *args) }, 50)
                }
            }
            center.addObserver(observer, NotificationCenter.messagesDidLoad)
            Utilities.stageQueue.postRunnable {
                fragment.messagesController.processLoadedMessages(
                    history, history.messages.size, dialogId, 0, 30, maxReadId, 0, false, comments.classGuid,
                    firstUnreadId, 0, 0, 0, 2, true, 0, threadMessages.last().id.toLong(), 1, false, 0, true, false, null,
                )
            }
        }
    }

    @JvmStatic
    fun applyReactions(
        items: List<Any>,
        albums: Map<MessageObject, List<MessageObject>>,
        list: ViewGroup?,
        dialogId: Long,
        messageId: Int,
        reactions: TLGen_MessageReactions,
    ) {
        for (item in items) {
            if (item !is MessageObject) continue
            for (message in albums[item] ?: listOf(item)) {
                if (message.dialogId == dialogId && message.id == messageId) MessageObject.updateReactions(message.messageOwner, reactions)
            }
        }
        list ?: return
        for (i in 0 until list.childCount) {
            val cell = list.getChildAt(i) as? FeedItemCell ?: continue
            val footer = cell.inu_footer.message ?: continue
            if (footer.dialogId == dialogId && footer.id == messageId) cell.inu_footer.update()
        }
    }
}
