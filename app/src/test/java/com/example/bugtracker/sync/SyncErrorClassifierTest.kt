package com.example.bugtracker.sync

import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.net.SocketTimeoutException

class SyncErrorClassifierTest {

    private fun http(code: Int) = HttpException(Response.error<Any>(code, "".toResponseBody()))

    @Test
    fun networkErrorsAreRetryable() {
        assertTrue(SyncErrorClassifier.isRetryable(SocketTimeoutException("timeout")))
    }

    @Test
    fun serverErrorsTimeoutsAndRateLimitsAreRetryable() {
        listOf(500, 502, 503, 408, 429).forEach {
            assertTrue("HTTP $it should be retryable", SyncErrorClassifier.isRetryable(http(it)))
        }
    }

    @Test
    fun clientErrorsAreNotRetryable() {
        listOf(400, 401, 403, 409, 413, 422).forEach {
            assertFalse("HTTP $it should not be retryable", SyncErrorClassifier.isRetryable(http(it)))
        }
    }

    @Test
    fun unexpectedExceptionsAreNotRetryable() {
        assertFalse(SyncErrorClassifier.isRetryable(IllegalStateException("Server response had no id")))
    }
}
