package com.qualityhoarder.analysis

import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A paid answer that is not fully posted yet: the final text, how many of its chunks are in the
 * channel, and the message id of the last one (the next chunk replies to it).
 */
@Serializable
data class SavedResult(val text: String, val chunksPosted: Int = 0, val lastMessageId: Long? = null)

/** Keeps a job's paid answer across retries, so a Telegram failure never buys it again. */
interface ResultStore {
    fun readResult(placeholderMessageId: Long): SavedResult?
    fun writeResult(placeholderMessageId: Long, result: SavedResult)
    fun deleteResult(placeholderMessageId: Long)
}

/**
 * Job payloads and their saved answers on disk, by placeholder id. WorkManager's input data is
 * capped at 10 KB, and a refinement carries up to 4096 characters of earlier analysis plus the
 * owner's text, so the worker gets only the placeholder id and reads the job from here. Files older
 * than a week (a job that never finished) are swept on each job write.
 */
class AnalysisJobStore(
    private val dir: File,
    private val clock: () -> Long = System::currentTimeMillis,
) : ResultStore {
    fun write(job: AnalysisJob) {
        dir.mkdirs()
        sweep()
        writeAtomically(jobFile(job.placeholderMessageId), AnalysisJobCodec.encode(job))
    }

    /** The job, or null when its file is missing or unreadable. */
    fun read(placeholderMessageId: Long): AnalysisJob? = try {
        AnalysisJobCodec.decode(jobFile(placeholderMessageId).readText())
    } catch (e: Exception) {
        null
    }

    /** Removes the job and its saved answer. */
    fun delete(placeholderMessageId: Long) {
        jobFile(placeholderMessageId).delete()
        deleteResult(placeholderMessageId)
    }

    override fun readResult(placeholderMessageId: Long): SavedResult? = try {
        json.decodeFromString(SavedResult.serializer(), resultFile(placeholderMessageId).readText())
    } catch (e: Exception) {
        null
    }

    override fun writeResult(placeholderMessageId: Long, result: SavedResult) {
        dir.mkdirs()
        writeAtomically(resultFile(placeholderMessageId), json.encodeToString(SavedResult.serializer(), result))
    }

    override fun deleteResult(placeholderMessageId: Long) {
        resultFile(placeholderMessageId).delete()
    }

    private fun writeAtomically(target: File, text: String) {
        val tmp = File(dir, target.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            target.delete()
            tmp.renameTo(target)
        }
    }

    private fun sweep() {
        val cutoff = clock() - MAX_AGE_MS
        dir.listFiles()?.filter { it.isFile && it.lastModified() < cutoff }?.forEach { it.delete() }
    }

    private fun jobFile(placeholderMessageId: Long) = File(dir, "$placeholderMessageId.json")
    private fun resultFile(placeholderMessageId: Long) = File(dir, "$placeholderMessageId.result")

    private companion object {
        const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
        val json = Json { ignoreUnknownKeys = true }
    }
}
