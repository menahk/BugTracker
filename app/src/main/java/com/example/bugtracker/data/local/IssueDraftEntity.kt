package com.example.bugtracker.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert

/**
 * An unsubmitted form (new issue or edit in progress). Persisting it in Room means the user's
 * typing survives leaving the screen, the app being killed, or a crash, not only rotation.
 */
@Entity(tableName = "issue_drafts")
data class IssueDraftEntity(
    /** The edited issue's localId, or [NEW_ISSUE_DRAFT_KEY] for a new issue. */
    @PrimaryKey
    @ColumnInfo(name = "draft_key")
    val draftKey: Long,
    val title: String,
    val description: String,
    val priority: Priority,
    val status: IssueStatus,
    @ColumnInfo(name = "saved_at")
    val savedAt: Long,
) {
    companion object {
        const val NEW_ISSUE_DRAFT_KEY = -1L
    }
}

@Dao
interface IssueDraftDao {
    @Query("SELECT * FROM issue_drafts WHERE draft_key = :draftKey")
    suspend fun get(draftKey: Long): IssueDraftEntity?

    @Upsert
    suspend fun upsert(draft: IssueDraftEntity)

    @Query("DELETE FROM issue_drafts WHERE draft_key = :draftKey")
    suspend fun delete(draftKey: Long)
}
