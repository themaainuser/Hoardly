package com.qualityhoarder.link

import java.math.BigInteger
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

sealed interface SourceLink { val url: String }

/** Any instagram.com link. [shortcode] is null when the path isn't a reel or post (e.g. a /share/ link). */
data class InstagramLink(override val url: String, val shortcode: String?) : SourceLink
data class OtherVideoLink(override val url: String, val host: String) : SourceLink

object LinkParser {
    private val urlRegex = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private val instagramKinds = mapOf("reel" to "reel", "reels" to "reel", "p" to "p")

    fun firstUrl(text: String?): String? =
        text?.let { urlRegex.find(it)?.value?.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '>', '"', '\'') }

    /**
     * Every instagram.com host is the Instagram platform, so its saves get the session cookies; a
     * path that isn't a reel or post keeps its own URL and has no shortcode.
     */
    fun classify(url: String): SourceLink? {
        val http = url.trim().toHttpUrlOrNull() ?: return null
        val host = http.host
        if (isInstagramHost(host)) {
            return instagramLink(http) ?: InstagramLink(stripQuery(http, host), null)
        }
        return OtherVideoLink(stripQuery(http, host), host)
    }

    /** A short link (`/share/...`) that must be resolved before it says what it points at. */
    fun isShareLink(url: String): Boolean = url.trim().toHttpUrlOrNull()?.encodedPath?.startsWith("/share/") == true

    /** An Instagram Story or highlight (`/stories/...`): not saved yet. */
    fun isInstagramStory(url: String): Boolean {
        val http = url.trim().toHttpUrlOrNull() ?: return false
        return isInstagramHost(http.host) && http.pathSegments.firstOrNull() == "stories"
    }

    private fun isInstagramHost(host: String) = host == "instagram.com" || host.endsWith(".instagram.com")

    private fun instagramLink(http: HttpUrl): InstagramLink? {
        val segments = http.pathSegments
        if (segments.firstOrNull() == "share") return null
        for (i in 0 until segments.size - 1) {
            val kind = instagramKinds[segments[i]] ?: continue
            val code = segments[i + 1]
            if (code.isEmpty() || code == "audio") continue
            return InstagramLink("https://www.instagram.com/$kind/$code/", code)
        }
        return null
    }

    private fun stripQuery(http: HttpUrl, host: String): String {
        val builder = http.newBuilder().fragment(null)
        when {
            isInstagramHost(host) -> builder.query(null)
            host == "youtube.com" || host.endsWith(".youtube.com") -> {
                builder.query(null)
                http.queryParameter("v")?.let { builder.addQueryParameter("v", it) }
            }
        }
        return builder.build().toString()
    }

    fun shortcodeToPk(shortcode: String): String {
        var pk = BigInteger.ZERO
        val base = BigInteger.valueOf(64)
        for (c in shortcode.take(11)) {
            val digit = ALPHABET.indexOf(c)
            require(digit >= 0) { "Invalid shortcode character" }
            pk = pk.multiply(base).add(BigInteger.valueOf(digit.toLong()))
        }
        return pk.toString()
    }
}
