package com.qualityhoarder.analysis

import com.qualityhoarder.core.CostLedger
import com.qualityhoarder.data.SaveRecord
import java.io.File

/** Shared fakes for the analysis job and the bot controller. */

class FakeVisionModel(var result: ModelResult = ModelResult("<b>What happens</b>\nA cat.", 0.42)) : VisionModel {
    data class Analyze(val prompt: String, val frames: List<ByteArray>, val wav: ByteArray?)

    val analyzeCalls = mutableListOf<Analyze>()
    val refineCalls = mutableListOf<String>()
    /** Thrown by every call while set. */
    var error: Exception? = null
    /** Runs at the start of every call, e.g. to check what is on disk at that moment. */
    var onCall: () -> Unit = {}

    override suspend fun analyze(prompt: String, frames: List<ByteArray>, wav: ByteArray?): ModelResult {
        onCall()
        analyzeCalls += Analyze(prompt, frames, wav)
        error?.let { throw it }
        return result
    }

    override suspend fun refine(prompt: String): ModelResult {
        onCall()
        refineCalls += prompt
        error?.let { throw it }
        return result
    }
}

/** Writes a small "video" into the given folder, or returns null when [missing] is set. */
class FakeVideoSource : VideoSource {
    val calls = mutableListOf<Pair<String, File>>()
    var missing = false
    var error: Exception? = null

    override suspend fun fetch(save: SaveRecord, dir: File): File? {
        calls += save.id to dir
        error?.let { throw it }
        if (missing) return null
        dir.mkdirs()
        return File(dir, "video.mp4").apply { writeBytes(byteArrayOf(0, 0, 0, 24)) }
    }
}

class FakeMediaSampler(
    var sample: MediaSample = MediaSample(List(12) { byteArrayOf(it.toByte()) }, byteArrayOf(82, 73, 70, 70)),
) : MediaSampler {
    val calls = mutableListOf<File>()
    /** Whether each sampled file existed while it was sampled. */
    val existed = mutableListOf<Boolean>()
    var error: Exception? = null

    override suspend fun sample(video: File): MediaSample {
        calls += video
        existed += video.isFile
        error?.let { throw it }
        return sample
    }
}

class FakeCostLedger : CostLedger {
    val added = mutableListOf<Long>()
    override suspend fun add(micros: Long) {
        added += micros
    }
}

class FakeAnalysisLauncher : AnalysisLauncher {
    val launched = mutableListOf<AnalysisJob>()
    override fun launch(job: AnalysisJob) {
        launched += job
    }
}
