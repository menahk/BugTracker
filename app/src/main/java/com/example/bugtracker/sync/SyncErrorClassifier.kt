package com.example.bugtracker.sync

import retrofit2.HttpException
import java.io.IOException

/** Decides whether a failed sync request is worth retrying with backoff. */
object SyncErrorClassifier {

    fun isRetryable(error: Throwable): Boolean = when (error) {
        is IOException -> true // timeouts, DNS, connection reset
        is HttpException -> isRetryableHttpCode(error.code())
        else -> false // malformed response / programming error: retrying won't help
    }

    /**
     * 5xx, 408 Request Timeout and 429 Too Many Requests are transient. Any other 4xx means the
     * server rejected this specific request (validation, auth, conflict) and resending the same
     * payload will fail the same way.
     */
    fun isRetryableHttpCode(code: Int): Boolean =
        code >= 500 || code == 408 || code == 429
}
