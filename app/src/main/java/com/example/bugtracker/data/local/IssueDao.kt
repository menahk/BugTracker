package com.example.bugtracker.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
abstract class IssueDao {

    // ---- Read ------------------------------------------------------------------------------

    /** Every issue the user should see (tombstones hidden), newest first. */
    @Query("SELECT * FROM issues WHERE sync_state != 'PENDING_DELETE' ORDER BY created_at DESC")
    abstract fun observeVisibleIssues(): Flow<List<IssueEntity>>

    @Query("SELECT * FROM issues WHERE local_id = :localId")
    abstract fun observeIssue(localId: Long): Flow<IssueEntity?>

    @Query("SELECT * FROM issues WHERE local_id = :localId")
    abstract suspend fun getIssue(localId: Long): IssueEntity?

    @Query("SELECT * FROM issues WHERE remote_id = :remoteId")
    abstract suspend fun findByRemoteId(remoteId: String): IssueEntity?

    @Query("SELECT * FROM issues WHERE client_id = :clientId")
    abstract suspend fun findByClientId(clientId: String): IssueEntity?

    // ---- Create / Update / Delete ----------------------------------------------------------

    @Insert
    abstract suspend fun insert(issue: IssueEntity): Long

    @Update
    abstract suspend fun update(issue: IssueEntity): Int

    @Upsert
    abstract suspend fun upsert(issue: IssueEntity)

    @Query("DELETE FROM issues WHERE local_id = :localId")
    abstract suspend fun deleteById(localId: Long): Int

    /** Soft delete: keep a tombstone so the deletion can be pushed to the server later. */
    @Query(
        """UPDATE issues SET sync_state = 'PENDING_DELETE', updated_at = :now,
           sync_attempts = 0, last_sync_error = NULL WHERE local_id = :localId"""
    )
    abstract suspend fun markPendingDelete(localId: Long, now: Long): Int

    // ---- Sync queue ------------------------------------------------------------------------

    /** Local changes still waiting for upload that have not exhausted their retries. */
    @Query(
        """SELECT * FROM issues WHERE sync_state != 'SYNCED' AND sync_attempts < :maxAttempts
           ORDER BY updated_at ASC"""
    )
    abstract suspend fun getPendingSync(maxAttempts: Int): List<IssueEntity>

    @Query("SELECT COUNT(*) FROM issues WHERE sync_state != 'SYNCED'")
    abstract fun observePendingCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM issues WHERE sync_state != 'SYNCED' AND sync_attempts >= :maxAttempts")
    abstract fun observeFailedCount(maxAttempts: Int): Flow<Int>

    /**
     * Marks an upload as done, but only if the row was not edited while the request was in
     * flight (optimistic concurrency on `updated_at`). Returns 0 if the row changed.
     */
    @Query(
        """UPDATE issues SET sync_state = 'SYNCED', remote_id = :remoteId, sync_attempts = 0,
           last_sync_error = NULL
           WHERE local_id = :localId AND updated_at = :expectedUpdatedAt AND sync_state = 'PENDING'"""
    )
    abstract suspend fun markSynced(localId: Long, remoteId: String, expectedUpdatedAt: Long): Int

    @Query("UPDATE issues SET remote_id = :remoteId WHERE local_id = :localId")
    abstract suspend fun setRemoteId(localId: Long, remoteId: String): Int

    /** Removes a tombstone after the server confirmed the delete (unless it was restored). */
    @Query(
        """DELETE FROM issues WHERE local_id = :localId AND sync_state = 'PENDING_DELETE'
           AND updated_at = :expectedUpdatedAt"""
    )
    abstract suspend fun deleteTombstone(localId: Long, expectedUpdatedAt: Long): Int

    @Query(
        """UPDATE issues SET sync_attempts = sync_attempts + 1, last_sync_error = :error
           WHERE local_id = :localId"""
    )
    abstract suspend fun recordSyncFailure(localId: Long, error: String)

    /** Non-retryable server rejection: exhaust the retry budget so the item is parked at once. */
    @Query(
        """UPDATE issues SET sync_attempts = :maxAttempts, last_sync_error = :error
           WHERE local_id = :localId"""
    )
    abstract suspend fun markSyncRejected(localId: Long, error: String, maxAttempts: Int)

    /** "Retry" action: give parked items a fresh retry budget. */
    @Query("UPDATE issues SET sync_attempts = 0 WHERE sync_state != 'SYNCED'")
    abstract suspend fun resetSyncAttempts(): Int

    @Query("SELECT remote_id FROM issues WHERE sync_state = 'SYNCED' AND remote_id IS NOT NULL")
    abstract suspend fun getSyncedRemoteIds(): List<String>

    @Query("DELETE FROM issues WHERE remote_id = :remoteId AND sync_state = 'SYNCED'")
    abstract suspend fun deleteSyncedByRemoteId(remoteId: String): Int

    /**
     * Applies a full server snapshot atomically. Conflict policy: local unsynced changes win
     * (they are uploaded next); otherwise the server copy wins.
     *
     * @param remoteIssues server issues already mapped to entities (localId = 0, remoteId set).
     */
    @Transaction
    open suspend fun mergeRemoteSnapshot(remoteIssues: List<IssueEntity>) {
        val seenRemoteIds = HashSet<String>(remoteIssues.size)
        for (remote in remoteIssues) {
            val remoteId = remote.remoteId ?: continue
            seenRemoteIds += remoteId
            val local = findByRemoteId(remoteId) ?: findByClientId(remote.clientId)
            when {
                local == null -> insert(remote)
                local.syncState == SyncState.SYNCED ->
                    update(remote.copy(localId = local.localId, clientId = local.clientId))
                // A create whose response was lost: link it so we PUT instead of POSTing again.
                local.remoteId == null -> setRemoteId(local.localId, remoteId)
                else -> Unit // Local edits pending: keep them, they'll be pushed.
            }
        }
        // Synced rows that vanished from the server were deleted remotely.
        getSyncedRemoteIds()
            .filterNot { it in seenRemoteIds }
            .forEach { deleteSyncedByRemoteId(it) }
    }
}
