package desu.inugram.ui

import android.annotation.SuppressLint
import android.content.Context
import desu.inugram.helpers.translate.RichMessageTranslator
import desu.inugram.helpers.translate.TranslationProviderHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.RichMessageLayout
import org.telegram.messenger.TranslateController
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.tl.TL_iv
import org.telegram.tlgen.TLGen_RichMessage
import org.telegram.tlgen.TLGen_messages_TranslatedText
import org.telegram.tlgen.TLMethod_messages_translateText
import org.telegram.ui.Components.TranslateAlert2
import org.telegram.ui.RestrictedLanguagesSelectActivity

@SuppressLint("ViewConstructor")
class ChangelogView(
    context: Context,
    private val account: Int,
    private val changelog: TLGen_RichMessage,
    private val onFailed: Runnable,
) : RichMessageLayout.PreviewView(context, account, null) {
    private var translated: TLGen_RichMessage? = null
    private var loading = false

    var showTranslation = false
        set(value) {
            field = value
            setTranslationLoading(loading && value)
            set(translated?.takeIf { value } ?: changelog)
            if (isAttachedToWindow) maybeTranslate()
        }

    init {
        setPadding(dp(23f), dp(15f), dp(23f), dp(8f))
        set(changelog)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        maybeTranslate()
    }

    private fun maybeTranslate() {
        if (!showTranslation || loading || translated != null) return
        loading = true
        setTranslationLoading(true)
        translate(account, changelog) {
            loading = false
            translated = it
            setTranslationLoading(false)
            if (!showTranslation) return@translate
            if (it != null) set(it) else AndroidUtilities.runOnUIThread(onFailed)
        }
    }

    companion object {
        private const val SOURCE_LANGUAGE = "en"
        private const val MAX_TEXTS_PER_REQUEST = 20

        private val cache = HashMap<List<String>, TLGen_RichMessage>()

        private fun getTargetLanguage(): String = TranslateController.normalizeLanguage(TranslateAlert2.getToLanguage())

        fun canTranslate(): Boolean =
            getTargetLanguage().substringBefore('-') != SOURCE_LANGUAGE &&
                SOURCE_LANGUAGE !in RestrictedLanguagesSelectActivity.getRestrictedLanguages()

        private fun translate(account: Int, changelog: TLGen_RichMessage, callback: (TLGen_RichMessage?) -> Unit) {
            val translator = RichMessageTranslator.create(account, listOf(changelog), listOf(SOURCE_LANGUAGE))
            if (translator == null || translator.texts.isEmpty()) {
                callback(null)
                return
            }
            val language = getTargetLanguage()
            val key = translator.texts.map { it.text } + language + TranslationProviderHelper.getCacheSuffix()
            cache[key]?.let {
                callback(it)
                return
            }

            val chunks = translator.texts.chunked(MAX_TEXTS_PER_REQUEST)
            val results = arrayOfNulls<List<TLRPC.TL_textWithEntities>>(chunks.size)
            var pending = chunks.size
            chunks.forEachIndexed { index, chunk ->
                val req = TLMethod_messages_translateText().apply {
                    flags = flags or 2
                    text.addAll(chunk)
                    to_lang = language
                }
                chunk.forEach { TranslationProviderHelper.setSourceLanguage(it, SOURCE_LANGUAGE) }
                ConnectionsManager.getInstance(account).sendRequest(req) { res, _ ->
                    AndroidUtilities.runOnUIThread {
                        results[index] = (res as? TLGen_messages_TranslatedText)?.result
                            ?.takeIf { it.size == chunk.size && it.none { text -> text.text.isNullOrEmpty() } }
                        if (--pending > 0) return@runOnUIThread
                        val message = if (null in results) null else translator.apply(results.flatMap { it.orEmpty() })?.firstOrNull()
                        if (message != null) {
                            val version = changelog.blocks.first()
                            if (version is TL_iv.pageBlockHeading1) message.blocks[0] = version
                            cache[key] = message
                        }
                        callback(message)
                    }
                }
            }
        }
    }
}
