package desu.inugram.helpers.media

import desu.inugram.helpers.InuUtils
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.DialogObject
import org.telegram.messenger.FileRefController
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.tlgen.TLGen_InputDocument_inputDocument
import org.telegram.tlgen.TLMethod_account_saveMusic
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory

object ProfileMusicHelper {
    fun canSave(message: MessageObject): Boolean {
        val document = message.document ?: return false
        return message.isMusic && document !is TLRPC.TL_documentEncrypted &&
            document.id != 0L && document.access_hash != 0L &&
            !DialogObject.isEncryptedDialog(message.dialogId)
    }

    fun isSaved(account: Int, message: MessageObject): Boolean {
        val document = message.document ?: return false
        return document.id in MessagesController.getInstance(account).savedMusicIds.ids
    }

    fun setSaved(fragment: BaseFragment, message: MessageObject, save: Boolean) {
        val document = message.document ?: return
        sendRequest(fragment, message, document, save, canRefresh = true)
    }

    private fun sendRequest(
        fragment: BaseFragment,
        message: MessageObject,
        document: TLRPC.Document,
        save: Boolean,
        canRefresh: Boolean,
    ) {
        val account = fragment.currentAccount
        val req = TLMethod_account_saveMusic().apply {
            unsave = !save
            id = TLGen_InputDocument_inputDocument().apply {
                id = document.id
                access_hash = document.access_hash
                file_reference = document.file_reference ?: ByteArray(0)
            }
        }
        ConnectionsManager.getInstance(account).sendRequest(req) { _, error ->
            AndroidUtilities.runOnUIThread {
                when {
                    error == null -> {
                        applySaved(account, document, save)
                        if (BulletinFactory.canShowBulletin(fragment)) {
                            BulletinFactory.of(fragment).createSimpleBulletin(
                                if (save) R.raw.saved_messages else R.raw.ic_delete,
                                LocaleController.getString(if (save) R.string.AudioSaveToMyProfileSaved else R.string.AudioSaveToMyProfileUnsaved),
                            ).show()
                        }
                    }

                    canRefresh && FileRefController.isFileRefError(error.text) ->
                        InuUtils.fetchMessage(account, message.dialogId, message.realId) { fresh ->
                            val freshDocument = fresh?.let(MessageObject::getDocument)
                            if (freshDocument?.id == document.id) {
                                sendRequest(fragment, message, freshDocument, save, canRefresh = false)
                            } else {
                                showError(fragment, error)
                            }
                        }

                    else -> showError(fragment, error)
                }
            }
        }
    }

    private fun showError(fragment: BaseFragment, error: TLRPC.TL_error) {
        if (BulletinFactory.canShowBulletin(fragment)) BulletinFactory.of(fragment).showForError(error)
    }

    private fun applySaved(account: Int, document: TLRPC.Document, save: Boolean) {
        val controller = MessagesController.getInstance(account)
        val selfId = UserConfig.getInstance(account).clientUserId
        controller.savedMusicIds.update(document.id, save)

        val playing = MediaController.getInstance().currentSavedMusicList
            ?.takeIf { it.currentAccount == account && it.dialogId == selfId }
        if (playing != null) {
            val existing = playing.list.firstOrNull { it.document?.id == document.id }
            if (save && existing == null) playing.add(document)
            if (!save && existing != null) playing.remove(existing)
            NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.musicListLoaded, playing)
        }

        val userFull = controller.getUserFull(selfId) ?: return
        if (save) {
            userFull.flags2 = userFull.flags2 or TLObject.FLAG_21
            userFull.saved_music = document
            MessagesStorage.getInstance(account).updateUserInfo(userFull, true)
            NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.profileMusicUpdated, selfId)
        } else if (userFull.saved_music?.id == document.id) {
            controller.loadFullUser(controller.getUser(selfId), 0, true)
        }
    }
}
