package com.maxrave.domain.data.player

/**
 * Generic player error wrapper
 */
data class PlayerError(
    val errorCode: Int,
    val errorCodeName: String,
    val message: String?,
    /** What failed, for the stack trace in the error report; null where the backend gives none (mpv). */
    val cause: Throwable? = null,
    /** The HTTP status YouTube answered with, when a request was refused. */
    val httpCode: Int? = null,
    /** Which extractor tier produced the stream (the info sheet's Extract source); filled by the handler before reporting. */
    val source: String? = null,
)
