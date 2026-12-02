package com.example.bugtracker.data.remote

import com.example.bugtracker.data.local.IssueEntity
import com.example.bugtracker.data.local.IssueStatus
import com.example.bugtracker.data.local.Priority
import com.example.bugtracker.data.local.SyncState
import java.util.UUID

/**
 * Wire format for an issue. Fields are nullable because Gson fills objects reflectively and
 * ignores Kotlin null-safety; mapping to [IssueEntity] applies safe defaults.
 */
data class IssueDto(
    val id: String? = null,
    val clientId: String? = null,
    val title: String? = null,
    val description: String? = null,
    val priority: String? = null,
    val status: String? = null,
    val createdAt: Long? = null,
    val updatedAt: Long? = null,
)

fun IssueEntity.toDto() = IssueDto(
    id = remoteId,
    clientId = clientId,
    title = title,
    description = description,
    priority = priority.name,
    status = status.name,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

/** Maps a server issue to a SYNCED entity (localId = 0; the DAO merge assigns the real one). */
fun IssueDto.toSyncedEntity(now: Long): IssueEntity = IssueEntity(
    remoteId = id,
    clientId = clientId ?: UUID.randomUUID().toString(),
    title = title.orEmpty(),
    description = description.orEmpty(),
    priority = enumOrDefault(priority, Priority.MEDIUM),
    status = enumOrDefault(status, IssueStatus.OPEN),
    createdAt = createdAt ?: now,
    updatedAt = updatedAt ?: now,
    syncState = SyncState.SYNCED,
)

private inline fun <reified T : Enum<T>> enumOrDefault(value: String?, default: T): T =
    enumValues<T>().firstOrNull { it.name.equals(value, ignoreCase = true) } ?: default
