package com.qualityhoarder.save

import com.qualityhoarder.data.SaveRecord
import com.qualityhoarder.instagram.CommentsResult
import com.qualityhoarder.instagram.CommentsStatus
import com.qualityhoarder.media.MediaFetcher
import com.qualityhoarder.media.MediaInfo
import com.qualityhoarder.testing.info
import java.io.File
import java.io.RandomAccessFile

/** Shared fakes for the save pipeline. Later tasks may reuse them. */

class FakeMediaFetcher(var info: MediaInfo = info()) : MediaFetcher {
    data class Probe(val url: String, val cookiesFile: File?, val wantComments: Boolean)
    data class Download(val url: String, val spec: String, val cookiesFile: File?, val outDir: File)

    val probes = mutableListOf<Probe>()
    val downloads = mutableListOf<Download>()

    /** Size in bytes of the real file that [download] writes. */
    var downloadBytes: Long = 4L shl 20
    /** Thrown by every probe while set. */
    var probeError: Exception? = null
    /** Thrown by every download while set. */
    var downloadError: Exception? = null

    override suspend fun probe(url: String, cookiesFile: File?, wantComments: Boolean): MediaInfo {
        probes += Probe(url, cookiesFile, wantComments)
        probeError?.let { throw it }
        return info
    }

    override suspend fun download(url: String, spec: String, cookiesFile: File?, outDir: File): File {
        downloads += Download(url, spec, cookiesFile, outDir)
        downloadError?.let { throw it }
        outDir.mkdirs()
        val f = File(outDir, "video.mp4")
        RandomAccessFile(f, "rw").use { it.setLength(downloadBytes) }
        return f
    }
}

class FakeCommentsSource(
    var result: CommentsResult = CommentsResult(
        listOf(CommentDoc("a_user", "nice cut", 3L, "2026-12-10T19:00:00Z")),
        CommentsStatus.OK, null, false,
    ),
) : CommentsSource {
    data class Fetch(val saveId: String, val limit: Int)

    val calls = mutableListOf<Fetch>()
    /** Thrown by every fetch while set. */
    var error: Exception? = null

    override suspend fun fetch(record: SaveRecord, limit: Int): CommentsResult {
        calls += Fetch(record.id, limit)
        error?.let { throw it }
        return result
    }
}

class FakeChannelPoster : ChannelPoster {
    /** One successful post. [content] is the JSON text for "json" posts. */
    data class Call(
        val kind: String,
        val replyTo: Long?,
        val saveId: String?,
        val text: String?,
        val fileName: String?,
        val content: String?,
        val width: Int? = null,
        val height: Int? = null,
        val durationSec: Int? = null,
    )

    val calls = mutableListOf<Call>()
    val jsonMessageId = 500L
    val videoMessageId = 501L
    val textMessageId = 502L

    /** Thrown by every postJson while set. */
    var failJson: Exception? = null
    /** Thrown by the next postJson only. */
    var failJsonOnce: Exception? = null
    /** Thrown by every postVideo while set. */
    var failVideo: Exception? = null
    /** Thrown by the next postVideo only. */
    var failVideoOnce: Exception? = null

    override suspend fun postJson(file: File, fileName: String): Posted {
        failJson?.let { throw it }
        failJsonOnce?.let { failJsonOnce = null; throw it }
        calls += Call("json", null, null, null, fileName, file.readText())
        return Posted(jsonMessageId, "json-file-id")
    }

    override suspend fun postVideo(
        file: File, caption: String, replyTo: Long, saveId: String, width: Int?, height: Int?, durationSec: Int?,
    ): Posted {
        failVideo?.let { throw it }
        failVideoOnce?.let { failVideoOnce = null; throw it }
        check(file.isFile) { "video file missing" }
        calls += Call("video", replyTo, saveId, caption, file.name, null, width, height, durationSec)
        return Posted(videoMessageId, "video-file-id")
    }

    override suspend fun postTextWithButton(text: String, replyTo: Long, saveId: String): Posted {
        calls += Call("text", replyTo, saveId, text, null, null)
        return Posted(textMessageId, null)
    }
}

/** Stands in for `LinkResolver.resolve`: pass `fake::resolve` to the pipeline. */
class FakeShareResolver {
    val calls = mutableListOf<String>()
    /** What a resolve returns; null returns the URL unchanged. */
    var result: String? = null
    /** Thrown by every resolve while set. */
    var error: Exception? = null

    suspend fun resolve(url: String): String {
        calls += url
        error?.let { throw it }
        return result ?: url
    }
}

class FakeThumbnailer : Thumbnailer {
    val calls = mutableListOf<Pair<File, File>>()
    var fail = false

    override fun make(video: File, out: File): File? {
        calls += video to out
        if (fail) return null
        out.parentFile?.mkdirs()
        out.writeText("jpeg")
        return out
    }
}
