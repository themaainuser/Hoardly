package com.qualityhoarder.instagram

import com.qualityhoarder.core.InstagramSession
import com.qualityhoarder.save.CommentDoc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.Instant

enum class CommentsStatus { OK, PARTIAL, UNAVAILABLE }

data class CommentsResult(
    val comments: List<CommentDoc>,
    val status: CommentsStatus,
    val reason: String?,
    val sessionExpired: Boolean,
    /** True only when a page failed with a network error, so a later attempt may succeed. */
    val transient: Boolean = false,
)

object InstagramCommentsParser {
    /** Returns the top-level comments and the next cursor (`next_min_id`), if any. Throws on malformed JSON. */
    fun parse(json: String): Pair<List<CommentDoc>, String?> {
        val root = Json.parseToJsonElement(json) as? JsonObject ?: throw IllegalArgumentException("not an object")
        val items = (root["comments"] as? JsonArray) ?: JsonArray(emptyList())
        val comments = items.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val text = o.str("text") ?: return@mapNotNull null
            val created = (o["created_at"] as? JsonPrimitive)?.longOrNull
            CommentDoc(
                username = ((o["user"] as? JsonObject)?.str("username")),
                text = text,
                likeCount = (o["comment_like_count"] as? JsonPrimitive)?.longOrNull,
                postedAt = created?.let { Instant.ofEpochSecond(it).toString() },
            )
        }
        val next = root.str("next_min_id")?.takeIf { it.isNotEmpty() }
        return comments to next
    }

    private fun JsonObject.str(key: String): String? {
        val v: JsonElement = this[key] ?: return null
        if (v is JsonNull || v !is JsonPrimitive) return null
        return v.contentOrNull
    }
}

class InstagramCommentsClient(
    client: OkHttpClient,
    private val session: InstagramSession,
    private val baseUrl: HttpUrl = "https://www.instagram.com".toHttpUrl(),
    private val pageDelay: suspend () -> Unit = { delay(1500) },
) {
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    private class PageFailure(val reason: String, val sessionExpired: Boolean = false, val transient: Boolean = false)

    private sealed interface PageOutcome {
        class Ok(val comments: List<CommentDoc>, val next: String?) : PageOutcome
        class Fail(val failure: PageFailure) : PageOutcome
    }

    suspend fun fetch(pk: String, limit: Int): CommentsResult {
        if (!session.isLoggedIn) {
            return CommentsResult(emptyList(), CommentsStatus.UNAVAILABLE, "login required", true)
        }
        if (limit <= 0) return CommentsResult(emptyList(), CommentsStatus.OK, null, false)
        val all = ArrayList<CommentDoc>()
        var cursor: String? = null
        var first = true
        var pages = 0
        val maxPages = Math.ceil(limit / 10.0).toInt() + 2
        while (true) {
            if (!first) pageDelay()
            val outcome = withContext(Dispatchers.IO) { fetchPage(pk, cursor) }
            when (outcome) {
                is PageOutcome.Fail -> {
                    val f = outcome.failure
                    return CommentsResult(
                        all.toList(),
                        if (first) CommentsStatus.UNAVAILABLE else CommentsStatus.PARTIAL,
                        f.reason,
                        f.sessionExpired,
                        f.transient,
                    )
                }
                is PageOutcome.Ok -> {
                    all.addAll(outcome.comments)
                    first = false
                    if (all.size >= limit) {
                        return CommentsResult(all.take(limit), CommentsStatus.OK, null, false)
                    }
                    pages++
                    val next = outcome.next
                    // Stop on: no cursor, an empty page, a repeated cursor, or too many pages.
                    if (next == null || outcome.comments.isEmpty() || next == cursor || pages >= maxPages) {
                        return CommentsResult(all.toList(), CommentsStatus.OK, null, false)
                    }
                    cursor = next
                }
            }
        }
    }

    private fun fetchPage(pk: String, cursor: String?): PageOutcome {
        val url = baseUrl.newBuilder()
            .addPathSegments("api/v1/media/$pk/comments/")
            .addQueryParameter("can_support_threading", "true")
            .addQueryParameter("permalink_enabled", "false")
            .apply { if (cursor != null) addQueryParameter("min_id", cursor) }
            .build()
        val rb = Request.Builder().url(url).get()
            .header("X-IG-App-ID", "936619743392459")
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Referer", "https://www.instagram.com/")
            .header("User-Agent", USER_AGENT)
            .header("Cookie", session.cookieHeader())
        session.csrfToken?.takeIf { it.isNotEmpty() }?.let { rb.header("X-CSRFToken", it) }
        return try {
            http.newCall(rb.build()).execute().use { resp ->
                val code = resp.code
                if (code in 300..399) {
                    val loc = resp.header("Location").orEmpty()
                    return if (loc.contains("/accounts/login")) {
                        PageOutcome.Fail(PageFailure("login required", true))
                    } else {
                        PageOutcome.Fail(PageFailure("http $code"))
                    }
                }
                if (code == 401 || code == 403) {
                    return PageOutcome.Fail(PageFailure("http $code", sessionExpired = code == 401))
                }
                if (code !in 200..299) return PageOutcome.Fail(PageFailure("http $code"))
                val body = resp.body?.string().orEmpty()
                if (looksLikeLoginRequired(body)) {
                    return PageOutcome.Fail(PageFailure("login required", true))
                }
                try {
                    val (comments, next) = InstagramCommentsParser.parse(body)
                    PageOutcome.Ok(comments, next)
                } catch (e: Exception) {
                    PageOutcome.Fail(PageFailure("bad response"))
                }
            }
        } catch (e: IOException) {
            PageOutcome.Fail(PageFailure("network error", transient = true))
        }
    }

    private fun looksLikeLoginRequired(body: String): Boolean {
        val o = try { Json.parseToJsonElement(body) as? JsonObject } catch (e: Exception) { null } ?: return false
        if ((o["message"] as? JsonPrimitive)?.contentOrNull == "login_required") return true
        return (o["require_login"] as? JsonPrimitive)?.booleanOrNull == true
    }

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
