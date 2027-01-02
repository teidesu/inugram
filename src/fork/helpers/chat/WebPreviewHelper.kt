package desu.inugram.helpers.chat

import android.text.Spanned
import android.text.TextUtils
import android.util.Log
import desu.inugram.InuConfig
import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.tgnet.TLRPC
import org.telegram.tlgen.TLGen_WebPage
import org.telegram.ui.Components.URLSpanReplacement

object WebPreviewHelper {
    data class Replacement(val pattern: String, val replacement: String)

    val DEFAULT_REPLACEMENTS = listOf(
        Replacement("""(?:x|twitter)\.com/(.*)""", "fixupx.com/$1"),
        Replacement("""(?:www)?\.instagram\.com/(.*)""", "kkclip.com/$1"),
        Replacement("""(vm|vt|www)\.tiktok\.com/(.*)""", "$1.kktiktok.com/$2"),
        Replacement("""(?:www)?\.reddit\.com/(.*)""", "www.rxddit.com/$1"),
        Replacement("""bsky\.app/(.*)""", "fxbsky.app/$1"),
        Replacement("""www\.pixiv\.net/(.*)""", "www.phixiv.net/$1"),
    )

    fun load(): List<Replacement> {
        val json = InuConfig.WEB_PREVIEW_REPLACEMENTS.value
        if (json.isEmpty()) return DEFAULT_REPLACEMENTS
        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                Replacement(obj.getString("p"), obj.getString("r"))
            }
        } catch (_: Exception) {
            DEFAULT_REPLACEMENTS
        }
    }

    fun save(list: List<Replacement>) {
        val arr = JSONArray()
        for (r in list) {
            arr.put(JSONObject().apply {
                put("p", r.pattern)
                put("r", r.replacement)
            })
        }
        InuConfig.WEB_PREVIEW_REPLACEMENTS.value = arr.toString()
    }

    fun isDefault(): Boolean = InuConfig.WEB_PREVIEW_REPLACEMENTS.value.isEmpty()

    fun resetToDefault() {
        InuConfig.WEB_PREVIEW_REPLACEMENTS.value = ""
    }

    @JvmStatic
    fun shouldShowAllLines(webPage: TLGen_WebPage?): Boolean {
        if (webPage?.site_name == null) return false

        // crutch to make the admin log "original message" (which is a fake web preview lol) to show all lines
        if (webPage.site_name == LocaleController.getString(R.string.EventLogOriginalMessages)) return true;

        // stock only checks for site_name.lower() == "twitter", which is the old name that no longer applies
        // fix + expand it a bit
        val siteName = webPage.site_name.lowercase()
        if (siteName == "twitter" || siteName == "x (formerly twitter)") return true
        if (
            siteName == "bluesky social"
            || siteName == "witchsky"
            || siteName == "blacksky"
            || siteName == "deer.social"
            || siteName == "anartia"
        ) return true

        if (webPage.cached_page == null) {
            // also apply to fixupx and friends without instant view (i.e. non-threads)
            return siteName.contains("fixupx")
                || siteName.contains("fxtwitter")
                || siteName.contains("vxtwitter")
                || siteName.contains("girlcockx")
        }

        return false;
    }

    @JvmStatic
    fun allUrlsPresent(urls: List<CharSequence>?, text: CharSequence): Boolean {
        if (urls.isNullOrEmpty()) return false
        val spans = (text as? Spanned)?.getSpans(0, text.length, URLSpanReplacement::class.java)
        return urls.all { url ->
            TextUtils.indexOf(text, url) != -1 || spans?.any { TextUtils.equals(it.url, url) } == true
        }
    }

    fun hasUrl(text: CharSequence): Boolean =
        runCatching { AndroidUtilities.WEB_URL.matcher(text).find() }.getOrDefault(false) ||
            (text as? Spanned)?.getSpans(0, text.length, URLSpanReplacement::class.java)?.isNotEmpty() == true

    private fun findFirstUrl(text: CharSequence): String? {
        val matcher = AndroidUtilities.WEB_URL.matcher(text)
        while (matcher.find()) {
            if (matcher.start() > 0 && text[matcher.start() - 1] == '@') continue
            return matcher.group()
        }
        return (text as? Spanned)?.getSpans(0, text.length, URLSpanReplacement::class.java)?.firstOrNull()?.url
    }

    @JvmStatic
    fun createReplacedMedia(text: CharSequence): TLRPC.TL_messageMediaWebPage? {
        val url = findFirstUrl(text) ?: return null
        val replaced = applyReplacements(url)
        if (replaced == url) return null
        return TLRPC.TL_messageMediaWebPage().apply {
            webpage = TLRPC.TL_webPageUrlPending().apply {
                this.url = if ("://" in replaced) replaced else "https://$replaced"
            }
        }
    }

    @JvmStatic
    fun applyReplacements(url: String): String {
        if (!InuConfig.WEB_PREVIEW_REPLACEMENTS_ENABLED.value) return url
        val replacements = load()
        for (r in replacements) {
            try {
                val regex = Regex("(?<=https?://|\\s|^)" + r.pattern)
                if (regex.containsMatchIn(url)) {
                    val newUrl = regex.replaceFirst(url, r.replacement)
                    Log.d("WebPreviewHelper", "replacing url: $url -> $newUrl")
                    return newUrl
                }
            } catch (_: Exception) {
                // skip invalid regexes
            }
        }
        Log.d("WebPreviewHelper", "not replacing url: $url")
        return url
    }
}
