package com.qualityhoarder.media

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface MediaFetcher {
    suspend fun probe(url: String, cookiesFile: File?, wantComments: Boolean): MediaInfo
    suspend fun download(url: String, spec: String, cookiesFile: File?, outDir: File): File
}

class YtDlpMediaFetcher(context: Context) : MediaFetcher {
    private val appContext = context.applicationContext

    private fun ensureInit() {
        YoutubeDL.getInstance().init(appContext)
        FFmpeg.getInstance().init(appContext)
    }

    override suspend fun probe(url: String, cookiesFile: File?, wantComments: Boolean): MediaInfo =
        withContext(Dispatchers.IO) {
            val req = YoutubeDLRequest(url)
            req.addOption("--dump-single-json")
            req.addOption("--no-warnings")
            req.addOption("--no-playlist")
            if (cookiesFile != null) req.addOption("--cookies", cookiesFile.absolutePath)
            if (wantComments) {
                req.addOption("--write-comments")
                req.addOption("--extractor-args", "youtube:max_comments=50,all,0")
            }
            val out = run(req, cookiesFile).out
            YtDlpInfoParser.parse(out)
        }

    override suspend fun download(url: String, spec: String, cookiesFile: File?, outDir: File): File =
        withContext(Dispatchers.IO) {
            outDir.mkdirs()
            val req = YoutubeDLRequest(url)
            req.addOption("-f", spec)
            req.addOption("--merge-output-format", "mp4")
            req.addOption("--no-playlist")
            if (cookiesFile != null) req.addOption("--cookies", cookiesFile.absolutePath)
            req.addOption("-o", File(outDir, "video.%(ext)s").absolutePath)
            run(req, cookiesFile)
            val mp4 = File(outDir, "video.mp4")
            if (mp4.isFile) return@withContext mp4
            outDir.listFiles { f ->
                f.isFile && f.name.startsWith("video.") &&
                    !f.name.endsWith(".part") && !f.name.endsWith(".ytdl") && !f.name.endsWith(".temp")
            }?.singleOrNull() ?: throw IOException("yt-dlp finished but no video file was written")
        }

    private fun run(req: YoutubeDLRequest, cookiesFile: File?) = try {
        ensureInit()
        YoutubeDL.getInstance().execute(req, null, null)
    } catch (e: Exception) {
        throw IOException(scrub(e.message, cookiesFile))
    }

    private fun scrub(msg: String?, cookiesFile: File?): String {
        var m = msg ?: "yt-dlp failed"
        if (cookiesFile != null) {
            m = m.replace(cookiesFile.absolutePath, "<cookies>").replace(cookiesFile.path, "<cookies>")
        }
        return m
    }
}
