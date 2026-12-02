package com.example.bugtracker.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A bug / issue ticket stored on the device. Room is the single source of truth: the UI only
 * ever reads from this table, and the sync layer reconciles it with the backend.
 *
 * Enum columns are persisted by name (Room's built-in enum converter), so values stay readable in
 * the database and re-ordering the enum constants never corrupts data.
 */
@Entity(
    tableName = "issues",
    indices = [
        Index(value = ["remote_id"], unique = true),
        Index(value = ["client_id"], unique = true),
        Index(value = ["sync_state"]),
    ],
)
data class IssueEntity(
    /** Local primary key; stable even before the server has assigned an id. */
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "local_id")
    val localId: Long = 0,

    /** Id assigned by the backend. `null` until the first successful upload. */
    @ColumnInfo(name = "remote_id")
    val remoteId: String? = null,

    /**
     * Client-generated UUID sent with every upload. If a create request reaches the server but
     * its response is lost, the next pull uses this id to link the server copy instead of
     * uploading a duplicate.
     */
    @ColumnInfo(name = "client_id")
    val clientId: String,

    val title: String,
    val description: String,
    val priority: Priority,
    val status: IssueStatus,

    /** Creation date, epoch millis (UTC). */
    @ColumnInfo(name = "created_at")
    val createdAt: Long,

    /** Last local/remote modification, epoch millis. Also used for optimistic concurrency. */
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,

    // ---- Sync bookkeeping -------------------------------------------------------------------
    @ColumnInfo(name = "sync_state")
    val syncState: SyncState = SyncState.PENDING,

    /** Consecutive failed upload attempts; the item is parked once it reaches the retry cap. */
    @ColumnInfo(name = "sync_attempts", defaultValue = "0")
    val syncAttempts: Int = 0,

    @ColumnInfo(name = "last_sync_error")
    val lastSyncError: String? = null,
)

enum class Priority { LOW, MEDIUM, HIGH, CRITICAL }

enum class IssueStatus { OPEN, IN_PROGRESS, RESOLVED, CLOSED }

enum class SyncState {
    /** Local copy matches the server. */
    SYNCED,

    /** Created or edited offline; must be uploaded (POST if no remoteId, otherwise PUT). */
    PENDING,

    /** Deleted locally; row is kept as a hidden tombstone until the server delete succeeds. */
    PENDING_DELETE,
}
