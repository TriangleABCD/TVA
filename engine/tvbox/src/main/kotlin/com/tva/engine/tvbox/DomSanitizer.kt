package com.tva.engine.tvbox

import com.tva.core.network.executeCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Comment
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Fetches and compresses arbitrary target HTML pages into a clean, compact (<4KB)
 * structural DOM skeleton for QuickJS spider self-healing.
 * Strips scripts, styles, SVGs, iframes, comments, and ad bloat while retaining
 * selector-critical attributes (`id`, `class`, `href`, `src`, `data-original`, `title`).
 */
@Singleton
class DomSanitizer @Inject constructor(
    private val okHttpClient: OkHttpClient,
) {
    suspend fun fetchSanitizedDom(
        url: String,
        maxChars: Int = DEFAULT_MAX_CHARS,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val rawHtml = withTimeoutOrNull(8_000L) {
                val req = Request.Builder()
                    .url(url.trim())
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 13; TV) AppleWebKit/537.36 Chrome/120.0")
                    .get()
                    .build()
                okHttpClient.executeCancellable(req).use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code} fetching $url")
                    resp.body?.string().orEmpty()
                }
            } ?: error("拉取网页超时：$url")
            sanitizeHtml(rawHtml, maxChars)
        }
    }

    fun sanitizeHtml(rawHtml: String, maxChars: Int = DEFAULT_MAX_CHARS): String {
        if (rawHtml.isBlank()) return ""
        val doc = Jsoup.parse(rawHtml)
        doc.select("script, style, svg, noscript, iframe, canvas, path, meta, link, header nav .ad, [class*=advert], [id*=advert], [class*=banner-ad]").remove()

        val root = doc.body() ?: doc
        val sb = StringBuilder(maxChars.coerceAtMost(4096))
        renderSkeleton(root, sb, maxChars)
        val result = sb.toString().replace(Regex("\\s+"), " ").trim()
        return if (result.length > maxChars) result.take(maxChars) else result
    }

    private fun renderSkeleton(node: Node, out: StringBuilder, maxChars: Int) {
        if (out.length >= maxChars) return
        when (node) {
            is Comment -> return
            is TextNode -> {
                val text = node.text().trim().replace(Regex("\\s+"), " ")
                if (text.isNotEmpty()) {
                    val clipped = if (text.length > 64) text.take(64) + "…" else text
                    out.append(clipped)
                }
            }

            is Element -> {
                val tag = node.tagName().lowercase()
                if (tag in STRIPPED_TAGS) return
                val isContainer = tag != "body" && tag != "html"
                if (isContainer) {
                    out.append('<').append(tag)
                    KEEP_ATTRS.forEach { attr ->
                        val v = node.attr(attr).trim()
                        if (v.isNotEmpty()) {
                            val clippedVal = if (v.length > 100) v.take(100) else v
                            out.append(' ').append(attr).append("=\"").append(clippedVal).append('"')
                        }
                    }
                    out.append('>')
                }

                for (child in node.childNodes()) {
                    if (out.length >= maxChars) break
                    renderSkeleton(child, out, maxChars)
                }

                if (isContainer && out.length < maxChars) {
                    out.append("</").append(tag).append('>')
                }
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_CHARS = 3_800
        private val STRIPPED_TAGS = setOf("script", "style", "svg", "noscript", "iframe", "canvas", "path", "meta", "link", "head")
        private val KEEP_ATTRS = listOf("id", "class", "href", "src", "data-original", "data-src", "title", "alt")
    }
}
