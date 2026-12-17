package com.qualityhoarder.analysis

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One background analysis. Its result replaces the placeholder post [placeholderMessageId]. */
@Serializable
sealed interface AnalysisJob {
    val saveId: String?
    val placeholderMessageId: Long

    /** A new analysis of a save, around the owner's [idea] (null: no idea yet). */
    @Serializable
    @SerialName("analyze")
    data class Analyze(
        override val saveId: String,
        val idea: String?,
        override val placeholderMessageId: Long,
    ) : AnalysisJob

    /** A revision of the analysis post whose text is [repliedText], following [instruction]. */
    @Serializable
    @SerialName("refine")
    data class Refine(
        override val saveId: String?,
        val repliedText: String,
        val instruction: String,
        override val placeholderMessageId: Long,
    ) : AnalysisJob
}

/** Starts a job in the background and returns at once (the listener's handler must stay fast). */
interface AnalysisLauncher {
    fun launch(job: AnalysisJob)
}

/**
 * Pure: a job as JSON. The texts can be longer than WorkManager's 10 KB input data allows, so the
 * launcher stores this JSON in a file and passes the worker only the placeholder id.
 */
object AnalysisJobCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(job: AnalysisJob): String = json.encodeToString(AnalysisJob.serializer(), job)
    fun decode(s: String): AnalysisJob = json.decodeFromString(AnalysisJob.serializer(), s)
}
