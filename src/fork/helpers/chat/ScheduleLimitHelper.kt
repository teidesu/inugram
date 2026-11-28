package desu.inugram.helpers.chat

import android.os.SystemClock
import android.text.TextUtils
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.DialogObject
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.R
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.DialogsActivity
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

object ScheduleLimitHelper {
    private const val LIMIT = 100
    private const val STORAGE_WAIT_MS = 500L
    private const val SERVER_WAIT_MS = 5000L
    private const val CONFIRMED_TTL_MS = 2000L

    private class Confirmed(val account: Int, val counts: Map<Long, Int>, val at: Long)

    private var pending = false
    private var confirmed: Confirmed? = null

    @JvmStatic
    fun canSchedule(fragment: ChatActivity, text: CharSequence?): Boolean {
        val adding = (if (TextUtils.isEmpty(text?.trim())) 0 else 1) + forwardCount(fragment)
        return adding == 0 || fitsCached(fragment, adding)
    }

    @JvmStatic
    fun canScheduleForwards(fragment: ChatActivity): Boolean {
        val adding = forwardCount(fragment)
        return adding == 0 || fitsCached(fragment, adding)
    }

    @JvmStatic
    fun canSchedule(picker: DialogsActivity, targets: List<MessagesStorage.TopicKey>, perTarget: Int, retry: Runnable): Boolean {
        if (perTarget == 0) return true
        val adding = targets.groupingBy { it.dialogId }.eachCount().mapValues { it.value * perTarget }
        val account = picker.currentAccount
        val known = confirmed
        confirmed = null
        if (known != null && known.account == account && SystemClock.elapsedRealtime() - known.at < CONFIRMED_TTL_MS && known.counts.keys.containsAll(adding.keys)) {
            if (fits(picker, adding, known.counts)) return true
            picker.scheduleDate = 0
            picker.scheduleRepeatPeriod = 0
            return false
        }
        if (pending) return false
        pending = true
        serverCounts(account, adding.keys) { counts ->
            pending = false
            if (picker.isFinished || picker.parentActivity == null) return@serverCounts
            confirmed = Confirmed(account, counts, SystemClock.elapsedRealtime())
            retry.run()
        }
        return false
    }

    private fun forwardCount(fragment: ChatActivity): Int {
        val forwards = fragment.messagePreviewParams?.forwardMessages ?: return 0
        val selected = ArrayList<MessageObject>()
        forwards.getSelectedMessages(selected)
        return selected.size
    }

    private fun fitsCached(fragment: ChatActivity, adding: Int): Boolean {
        val dialogId = fragment.dialogId
        return fits(fragment, mapOf(dialogId to adding), cachedCounts(fragment.currentAccount, listOf(dialogId)))
    }

    private fun fits(fragment: BaseFragment, adding: Map<Long, Int>, queued: Map<Long, Int>): Boolean {
        val fits = adding.all { (dialogId, count) -> count + (queued[dialogId] ?: 0) <= LIMIT }
        if (!fits) {
            BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.MessageScheduledLimitReached)).show()
        }
        return fits
    }

    private fun cachedCounts(account: Int, dialogIds: Collection<Long>): Map<Long, Int> {
        val result = AtomicReference<Map<Long, Int>>(emptyMap())
        val latch = CountDownLatch(1)
        storageCounts(account, dialogIds) { counts ->
            result.set(counts.mapValues { it.value[0] + it.value[1] })
            latch.countDown()
        }
        latch.await(STORAGE_WAIT_MS, TimeUnit.MILLISECONDS)
        return result.get()
    }

    private fun serverCounts(account: Int, dialogIds: Set<Long>, done: (Map<Long, Int>) -> Unit) {
        val server = ConcurrentHashMap<Long, Int>()
        val left = AtomicInteger(dialogIds.size)
        val finished = AtomicBoolean(false)
        val finish = Runnable {
            if (!finished.compareAndSet(false, true)) return@Runnable
            storageCounts(account, dialogIds) { cached ->
                val counts = dialogIds.associateWith { (server[it] ?: cached[it]?.get(0) ?: 0) + (cached[it]?.get(1) ?: 0) }
                AndroidUtilities.runOnUIThread { done(counts) }
            }
        }
        val controller = MessagesController.getInstance(account)
        for (dialogId in dialogIds) {
            if (DialogObject.isEncryptedDialog(dialogId)) {
                if (left.decrementAndGet() == 0) finish.run()
                continue
            }
            val req = TLRPC.TL_messages_getScheduledHistory()
            req.peer = controller.getInputPeer(dialogId)
            ConnectionsManager.getInstance(account).sendRequest(req) { response, _ ->
                if (response is TLRPC.messages_Messages) server[dialogId] = response.messages.count { it.id > 0 }
                if (left.decrementAndGet() == 0) finish.run()
            }
        }
        AndroidUtilities.runOnUIThread(finish, SERVER_WAIT_MS)
    }

    private fun storageCounts(account: Int, dialogIds: Collection<Long>, done: (Map<Long, IntArray>) -> Unit) {
        val storage = MessagesStorage.getInstance(account)
        storage.storageQueue.postRunnable {
            val counts = HashMap<Long, IntArray>()
            try {
                val cursor = storage.database.queryFinalized(
                    "SELECT uid, SUM(mid > 0), SUM(mid < 0 AND send_state = ${MessageObject.MESSAGE_SEND_STATE_SENDING}) " +
                        "FROM scheduled_messages_v2 WHERE uid IN (${dialogIds.joinToString(",")}) GROUP BY uid",
                )
                try {
                    while (cursor.next()) counts[cursor.longValue(0)] = intArrayOf(cursor.intValue(1), cursor.intValue(2))
                } finally {
                    cursor.dispose()
                }
            } catch (e: Exception) {
                FileLog.e(e)
            }
            done(counts)
        }
    }
}
