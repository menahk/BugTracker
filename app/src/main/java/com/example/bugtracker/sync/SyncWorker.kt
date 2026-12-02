package com.example.bugtracker.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.bugtracker.BugTrackerApp
import com.example.bugtracker.data.SyncOutcome

/**
 * Runs one sync pass. Transient failures return [Result.retry], which makes WorkManager
 * re-run the work with exponential backoff (30s, 60s, 120s, ...) while respecting the network
 * constraint. After [MAX_RUN_ATTEMPTS] the work fails; the periodic sync or the next local
 * edit will try again later, and nothing is lost because the queue lives in Room.
 */
class SyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val repository = (applicationContext as BugTrackerApp).container.issueRepository
        return when (val outcome = repository.sync()) {
            SyncOutcome.Success -> Result.success()
            is SyncOutcome.Retry -> {
                Log.w(TAG, "Sync attempt ${runAttemptCount + 1} failed: ${outcome.reason}")
                if (runAttemptCount + 1 >= MAX_RUN_ATTEMPTS) {
                    Result.failure(workDataOf(KEY_ERROR to outcome.reason))
                } else {
                    Result.retry()
                }
            }
        }
    }

    companion object {
        private const val TAG = "SyncWorker"
        const val MAX_RUN_ATTEMPTS = 6
        const val KEY_ERROR = "error"
    }
}
