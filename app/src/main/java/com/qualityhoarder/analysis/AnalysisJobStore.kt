package com.qualityhoarder.analysis

import java.io.File

/**
 * Job payloads on disk, one file per placeholder id. WorkManager's input data is capped at 10 KB,
 * and a refinement carries up to 4096 characters of earlier analysis plus the owner's text, so the
 * worker gets only the placeholder id and reads the job from here. Files older than a week (a job
 * that never ran) are swept on each write.
 */
class AnalysisJobStore(private val dir: File, private val clock: () -> Long = System::currentTimeMillis) {
    fun write(job: AnalysisJob) {
        dir.mkdirs()
        sweep()
        val target = fileFor(job.placeholderMessageId)
        val tmp = File(dir, "${job.placeholderMessageId}.tmp")
        tmp.writeText(AnalysisJobCodec.encode(job))
        if (!tmp.renameTo(target)) {
            target.delete()
            tmp.renameTo(target)
        }
    }

    /** The job, or null when its file is missing or unreadable. */
    fun read(placeholderMessageId: Long): AnalysisJob? = try {
        AnalysisJobCodec.decode(fileFor(placeholderMessageId).readText())
    } catch (e: Exception) {
        null
    }

    fun delete(placeholderMessageId: Long) {
        fileFor(placeholderMessageId).delete()
    }

    private fun sweep() {
        val cutoff = clock() - MAX_AGE_MS
        dir.listFiles()?.filter { it.isFile && it.lastModified() < cutoff }?.forEach { it.delete() }
    }

    private fun fileFor(placeholderMessageId: Long) = File(dir, "$placeholderMessageId.json")

    private companion object {
        const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
    }
}
