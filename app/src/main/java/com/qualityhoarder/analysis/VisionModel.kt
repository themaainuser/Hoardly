package com.qualityhoarder.analysis

/**
 * The model's answer and what it cost in US dollars (null when the provider didn't say).
 * [truncated] means it stopped at the token limit, so the text is cut off.
 */
data class ModelResult(val text: String, val costUsd: Double?, val truncated: Boolean = false)

enum class ModelErrorKind {
    /** 401: the key is wrong, revoked or missing. */
    KEY_REJECTED,
    /** 402: the account is out of credits. */
    NO_CREDITS,
    /** 408, 429 or 5xx: worth retrying later. */
    BUSY,
    /** No HTTP answer at all. */
    NETWORK,
    /** An answer with no usable text. */
    EMPTY,
    /** Any other refusal (400, 403, …): retrying the same request won't help. */
    REFUSED,
}

/**
 * A failed model call. The message never holds the key or the server's text. [costUsd] is set when
 * the call was still billed (an empty answer after the model ran), so the cost is not lost.
 */
class ModelException(val kind: ModelErrorKind, val costUsd: Double? = null) : Exception("The model call failed ($kind)")

/** The analysing model. [analyze] sees the frames (JPEG) and the audio (WAV); [refine] is text only. */
interface VisionModel {
    suspend fun analyze(prompt: String, frames: List<ByteArray>, wav: ByteArray?): ModelResult
    suspend fun refine(prompt: String): ModelResult
}
