package com.qualityhoarder.media

import com.qualityhoarder.save.CommentDoc
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject

/** Parses yt-dlp `--dump-single-json` output. */
object YtDlpInfoParser {
    fun parse(json: String, commentLimit: Int = 50): MediaInfo {
        val root = Json.parseToJsonElement(json).jsonObject
        val duration = root.dbl("duration")

        val formats = (root["formats"] as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.let { f -> format(f, duration) } }
            ?: emptyList()
        val all = if (formats.isEmpty() && root.str("vcodec").let { it != null && it != "none" }) {
            listOf(format(root, duration)!!)
        } else formats

        return MediaInfo(
            description = root.str("description"),
            uploader = handle(root),
            timestampSec = root.long("timestamp"),
            durationSec = duration?.toInt(),
            likeCount = root.long("like_count"),
            viewCount = root.long("view_count"),
            width = root.long("width")?.toInt(),
            height = root.long("height")?.toInt(),
            isVideo = all.any { it.hasVideo },
            formats = all,
            comments = comments(root["comments"], commentLimit),
        )
    }

    /**
     * The uploader's handle (shown as "@handle"). On Instagram `uploader` is the full name and
     * `channel` the username; on YouTube `uploader` is the display name and `uploader_id` "@handle".
     * Blank values count as missing.
     */
    private fun handle(root: JsonObject): String? {
        fun clean(k: String) = root.str(k)?.trim()?.takeIf { it.isNotEmpty() }
        return when ((root.str("extractor_key") ?: root.str("extractor"))?.lowercase()) {
            "instagram" -> clean("channel")
            "youtube" -> clean("uploader_id")?.removePrefix("@")?.takeIf { it.isNotBlank() }
            else -> clean("uploader") ?: clean("channel") ?: clean("uploader_id")
        }
    }

    private fun format(f: JsonObject, durationSec: Double?): MediaFormat? {
        val id = f.str("format_id") ?: return null
        val tbr = f.dbl("tbr")
        val est = f.long("filesize") ?: f.long("filesize_approx")
            ?: if (tbr != null && durationSec != null) (tbr * durationSec / 8 * 1000).toLong() else null
        val hasVideo = f.str("vcodec") != "none" && (f.str("vcodec") != null || f.long("height") != null)
        val hasAudio = f.str("acodec") != "none" && f.str("acodec") != null
        return MediaFormat(
            id = id,
            ext = f.str("ext"),
            hasVideo = hasVideo,
            hasAudio = hasAudio,
            height = f.long("height")?.toInt(),
            estBytes = est,
            vcodec = f.str("vcodec"),
            acodec = f.str("acodec"),
            // An audio-only stream's total bitrate is its audio bitrate.
            abr = f.dbl("abr") ?: if (hasAudio && !hasVideo) tbr else null,
        )
    }

    private fun comments(el: JsonElement?, limit: Int): List<CommentDoc> {
        val arr = el as? JsonArray ?: return emptyList()
        return arr.mapNotNull { it as? JsonObject }
            .filter { (it.str("parent") ?: "root") == "root" }
            .mapNotNull { c ->
                val text = c.str("text") ?: return@mapNotNull null
                CommentDoc(
                    username = c.str("author"),
                    text = text,
                    likeCount = c.long("like_count"),
                    postedAt = c.long("timestamp")?.let { Instant.ofEpochSecond(it).toString() },
                )
            }
            .distinctBy { it.username to it.text }
            .take(limit.coerceAtLeast(0))
    }

    private fun JsonObject.prim(k: String): JsonPrimitive? =
        (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }
    private fun JsonObject.str(k: String): String? = prim(k)?.content
    private fun JsonObject.dbl(k: String): Double? = prim(k)?.doubleOrNull
    private fun JsonObject.long(k: String): Long? = prim(k)?.doubleOrNull?.toLong()
}
