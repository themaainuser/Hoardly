package com.qualityhoarder.save

import com.qualityhoarder.data.SaveRecord
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.time.format.DateTimeFormatter
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class CommentDoc(
    val username: String?,
    val text: String,
    @SerialName("like_count") val likeCount: Long?,
    @SerialName("posted_at") val postedAt: String?,
)

@Serializable
data class SourceDoc(
    val platform: String,
    val url: String,
    val shortcode: String?,
    val uploader: String?,
    @SerialName("posted_at") val postedAt: String?,
    @SerialName("duration_sec") val durationSec: Int?,
    @SerialName("like_count") val likeCount: Long?,
    @SerialName("view_count") val viewCount: Long?,
)

@Serializable
data class VideoDoc(
    @SerialName("size_bytes") val sizeBytes: Long?,
    val width: Int?,
    val height: Int?,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class SaveDocument(
    @EncodeDefault val schema: String = SCHEMA,
    val id: String,
    @EncodeDefault val kind: String = "video",
    @SerialName("saved_at") val savedAt: String,
    @SerialName("my_note") val myNote: String?,
    val source: SourceDoc,
    val caption: String?,
    @SerialName("comments_status") val commentsStatus: String,
    val comments: List<CommentDoc>,
    val video: VideoDoc?,
) {
    companion object { const val SCHEMA = "qualityhoarder.save/v1" }
}

object SaveDocumentJson {
    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
        prettyPrint = true
        explicitNulls = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun encode(doc: SaveDocument): String = json.encodeToString(SaveDocument.serializer(), doc)
    fun decode(s: String): SaveDocument = json.decodeFromString(SaveDocument.serializer(), s)

    internal fun decodeComments(s: String): List<CommentDoc> =
        json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(CommentDoc.serializer()), s)

    /** The compact form stored in `SaveRecord.commentsJson` (nulls are written, as by default). */
    internal fun encodeComments(comments: List<CommentDoc>): String =
        Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(CommentDoc.serializer()), comments)
}

fun SaveRecord.toDocument(zone: ZoneId = ZoneId.systemDefault()): SaveDocument = SaveDocument(
    id = id,
    savedAt = Instant.ofEpochMilli(savedAt).atZone(zone).toOffsetDateTime()
        .truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
    myNote = note,
    source = SourceDoc(
        platform = platform, url = url, shortcode = shortcode, uploader = uploader,
        postedAt = postedAt?.let {
            Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS)
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        },
        durationSec = durationSec, likeCount = likeCount, viewCount = viewCount,
    ),
    caption = caption,
    commentsStatus = commentsStatus ?: "unavailable",
    comments = commentsJson?.let { SaveDocumentJson.decodeComments(it) } ?: emptyList(),
    video = if (noVideo) null else VideoDoc(sizeBytes = sizeBytes, width = width, height = height),
)
