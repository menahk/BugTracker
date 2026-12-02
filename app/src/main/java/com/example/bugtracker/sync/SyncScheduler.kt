package com.example.bugtracker.sync

import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.concurrent.TimeUnit

/** Abstraction the repository uses to ask for a sync (keeps WorkManager out of data tests). */
interface SyncRequester {
    /** Queue a sync after the current one (if any); runs when the network is available. */
    fun requestSync()

    /** User-initiated: replace any queued/backing-off sync and run as soon as possible. */
    fun syncNow()
}

enum class SyncStatus { IDLE, RUNNING, WAITING_RETRY, FAILED }

/**
 * WorkManager-based scheduling. WorkManager persists requests across app restarts and reboots,
 * waits for connectivity via constraints, and applies exponential backoff on Result.retry().
 */
class SyncScheduler(private val workManager: WorkManager) : SyncRequester {

    private val networkConstraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    override fun requestSync() = enqueueOneTime(ExistingWorkPolicy.APPEND_OR_REPLACE)

    override fun syncNow() = enqueueOneTime(ExistingWorkPolicy.REPLACE)

    private fun enqueueOneTime(policy: ExistingWorkPolicy) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(networkConstraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, INITIAL_BACKOFF_SECONDS, TimeUnit.SECONDS)
            .addTag(SYNC_TAG)
            .build()
        workManager.enqueueUniqueWork(ONE_TIME_WORK_NAME, policy, request)
    }

    /** Periodic pull so changes made by teammates show up even without local edits. */
    fun schedulePeriodicSync() {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(networkConstraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, INITIAL_BACKOFF_SECONDS, TimeUnit.SECONDS)
            .addTag(SYNC_TAG)
            .build()
        workManager.enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    fun observeStatus(): Flow<SyncStatus> =
        workManager.getWorkInfosForUniqueWorkFlow(ONE_TIME_WORK_NAME).map { infos ->
            val info = infos.lastOrNull() ?: return@map SyncStatus.IDLE
            when (info.state) {
                WorkInfo.State.RUNNING -> SyncStatus.RUNNING
                WorkInfo.State.ENQUEUED ->
                    if (info.runAttemptCount > 0) SyncStatus.WAITING_RETRY else SyncStatus.IDLE
                WorkInfo.State.FAILED -> SyncStatus.FAILED
                else -> SyncStatus.IDLE
            }
        }

    companion object {
        const val ONE_TIME_WORK_NAME = "issue-sync"
        const val PERIODIC_WORK_NAME = "issue-sync-periodic"
        const val SYNC_TAG = "sync"
        const val INITIAL_BACKOFF_SECONDS = 30L
    }
}
