package com.example.bugtracker.data

import com.example.bugtracker.data.local.IssueDao
import com.example.bugtracker.data.local.IssueDraftDao
import com.example.bugtracker.data.local.IssueDraftEntity
import com.example.bugtracker.data.local.IssueDraftEntity.Companion.NEW_ISSUE_DRAFT_KEY
import com.example.bugtracker.data.local.IssueEntity
import com.example.bugtracker.data.local.IssueStatus
import com.example.bugtracker.data.local.Priority
import com.example.bugtracker.data.local.SyncState
import com.example.bugtracker.data.remote.IssueApi
import com.example.bugtracker.data.remote.toDto
import com.example.bugtracker.data.remote.toSyncedEntity
import com.example.bugtracker.sync.SyncErrorClassifier
import com.example.bugtracker.sync.SyncRequester
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.HttpException
import java.io.IOException
import java.util.UUID

/** Result of one sync pass, consumed by the WorkManager worker. */
sealed interface SyncOutcome {
    data object Success : SyncOutcome
    data class Retry(val reason: String) : SyncOutcome
}

/**
 * Offline-first repository. All writes go to Room first and are queued for upload, so CRUD
 * works without a network; [sync] reconciles the local database with the backend.
 *
 * Writes run in [externalScope] (application-lifetime) so a submission is never lost when the
 * calling screen is rotated or closed mid-save.
 */
class IssueRepository(
    private val dao: IssueDao,
    private val draftDao: IssueDraftDao,
    private val api: IssueApi,
    private val syncRequester: SyncRequester,
    private val externalScope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val syncMutex = Mutex()

    // ---- Read ------------------------------------------------------------------------------

    fun observeIssues(): Flow<List<IssueEntity>> = dao.observeVisibleIssues()

    fun observeIssue(localId: Long): Flow<IssueEntity?> = dao.observeIssue(localId)

    suspend fun getIssue(localId: Long): IssueEntity? = dao.getIssue(localId)

    fun observePendingCount(): Flow<Int> = dao.observePendingCount()

    fun observeFailedCount(): Flow<Int> = dao.observeFailedCount(MAX_ITEM_ATTEMPTS)

    // ---- Create / Update / Delete ----------------------------------------------------------

    suspend fun createIssue(
        title: String,
        description: String,
        priority: Priority,
        status: IssueStatus,
    ): Long = runDetached {
        val now = clock()
        val id = dao.insert(
            IssueEntity(
                clientId = UUID.randomUUID().toString(),
                title = title,
                description = description,
                priority = priority,
                status = status,
                createdAt = now,
                updatedAt = now,
                syncState = SyncState.PENDING,
            )
        )
        draftDao.delete(NEW_ISSUE_DRAFT_KEY)
        syncRequester.requestSync()
        id
    }

    suspend fun updateIssue(
        localId: Long,
        title: String,
        description: String,
        priority: Priority,
        status: IssueStatus,
    ): Unit = runDetached {
        val existing = dao.getIssue(localId) ?: return@runDetached
        dao.update(
            existing.copy(
                title = title,
                description = description,
                priority = priority,
                status = status,
                updatedAt = clock(),
                syncState = SyncState.PENDING,
                syncAttempts = 0,
                lastSyncError = null,
            )
        )
        draftDao.delete(localId)
        syncRequester.requestSync()
    }

    /** Deletes locally; never-uploaded rows vanish, others become tombstones until synced. */
    suspend fun deleteIssue(localId: Long): Unit = runDetached {
        val existing = dao.getIssue(localId) ?: return@runDetached
        draftDao.delete(localId)
        if (existing.remoteId == null) {
            dao.deleteById(localId)
        } else {
            dao.markPendingDelete(localId, clock())
            syncRequester.requestSync()
        }
    }

    /** Undo for [deleteIssue]: re-queues the original row as a pending upsert. */
    suspend fun restoreIssue(original: IssueEntity): Unit = runDetached {
        dao.upsert(
            original.copy(
                syncState = SyncState.PENDING,
                updatedAt = clock(),
                syncAttempts = 0,
                lastSyncError = null,
            )
        )
        syncRequester.requestSync()
    }

    /** Gives items that exhausted their retry budget another chance, then syncs immediately. */
    suspend fun retryFailedSyncs(): Unit = runDetached {
        dao.resetSyncAttempts()
        syncRequester.syncNow()
    }

    // ---- Drafts (in-progress submissions) --------------------------------------------------

    suspend fun getDraft(draftKey: Long): IssueDraftEntity? = draftDao.get(draftKey)

    /** Detached so a draft flushed from onStop() is written even as the screen goes away. */
    suspend fun saveDraft(draft: IssueDraftEntity): Unit = runDetached {
        draftDao.upsert(draft.copy(savedAt = clock()))
    }

    suspend fun discardDraft(draftKey: Long): Unit = runDetached { draftDao.delete(draftKey) }

    // ---- Sync ------------------------------------------------------------------------------

    /**
     * One sync pass: pull the server snapshot (which also links "lost" creates via clientId),
     * then push queued local changes. Serialised with a mutex because periodic and one-off
     * workers may overlap.
     */
    suspend fun sync(): SyncOutcome = syncMutex.withLock {
        try {
            val remote = api.getIssues()
            val now = clock()
            dao.mergeRemoteSnapshot(remote.filter { it.id != null }.map { it.toSyncedEntity(now) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            return SyncOutcome.Retry("Network unavailable: ${e.message}")
        } catch (e: Exception) {
            return SyncOutcome.Retry("Pull failed: ${e.describe()}")
        }
        pushPendingChanges()
    }

    private suspend fun pushPendingChanges(): SyncOutcome {
        var retryReason: String? = null
        for (issue in dao.getPendingSync(MAX_ITEM_ATTEMPTS)) {
            try {
                pushOne(issue)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                // Connectivity dropped: stop now and don't burn the item's retry budget.
                return SyncOutcome.Retry("Network unavailable: ${e.message}")
            } catch (e: Exception) {
                if (SyncErrorClassifier.isRetryable(e)) {
                    dao.recordSyncFailure(issue.localId, e.describe())
                    retryReason = "Upload failed for '${issue.title}': ${e.describe()}"
                } else {
                    // Rejected by the server (e.g. 400/422): retrying the same payload can't
                    // succeed, so park the item now instead of backing off the whole queue.
                    dao.markSyncRejected(issue.localId, e.describe(), MAX_ITEM_ATTEMPTS)
                }
            }
        }
        return retryReason?.let { SyncOutcome.Retry(it) } ?: SyncOutcome.Success
    }

    private suspend fun pushOne(issue: IssueEntity) {
        when (issue.syncState) {
            SyncState.SYNCED -> Unit
            SyncState.PENDING_DELETE -> {
                issue.remoteId?.let { deleteRemote(it) }
                dao.deleteTombstone(issue.localId, issue.updatedAt)
            }
            SyncState.PENDING -> {
                val dto = issue.toDto()
                val saved = if (issue.remoteId == null) {
                    api.createIssue(dto)
                } else {
                    try {
                        api.updateIssue(issue.remoteId, dto)
                    } catch (e: HttpException) {
                        // Deleted on the server by someone else: re-create our copy.
                        if (e.code() == 404) api.createIssue(dto.copy(id = null)) else throw e
                    }
                }
                val remoteId = saved.id ?: issue.remoteId
                    ?: throw IllegalStateException("Server response had no id")

                if (dao.markSynced(issue.localId, remoteId, issue.updatedAt) == 0) {
                    // Edited or deleted while the request was in flight.
                    val stillExists = dao.setRemoteId(issue.localId, remoteId) > 0
                    if (!stillExists && issue.remoteId == null) {
                        // User deleted a not-yet-uploaded issue mid-create: undo it remotely.
                        runCatching { deleteRemote(remoteId) }
                    }
                }
            }
        }
    }

    private suspend fun deleteRemote(remoteId: String) {
        val response = api.deleteIssue(remoteId)
        if (!response.isSuccessful && response.code() != 404) throw HttpException(response)
    }

    /** Runs [block] in the application scope so caller cancellation can't abort a write. */
    private suspend fun <T> runDetached(block: suspend () -> T): T =
        externalScope.async { block() }.await()

    private fun Throwable.describe(): String = when (this) {
        is HttpException -> "HTTP ${code()} ${message()}".trim()
        else -> message ?: javaClass.simpleName
    }

    companion object {
        /** Per-item upload attempts before the item is parked as "failed" (manual retry). */
        const val MAX_ITEM_ATTEMPTS = 5
    }
}
