package com.example.bugtracker.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IssueDaoTest {

    private lateinit var db: BugTrackerDatabase
    private lateinit var dao: IssueDao

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            BugTrackerDatabase::class.java,
        ).build()
        dao = db.issueDao()
    }

    @After
    fun tearDown() = db.close()

    private fun issue(clientId: String, updatedAt: Long = 1L, remoteId: String? = null) =
        IssueEntity(
            clientId = clientId,
            remoteId = remoteId,
            title = "Crash on login",
            description = "NPE in LoginFragment",
            priority = Priority.HIGH,
            status = IssueStatus.OPEN,
            createdAt = 1L,
            updatedAt = updatedAt,
        )

    @Test
    fun insertReadUpdateDelete() = runTest {
        val id = dao.insert(issue("c1"))
        assertEquals("Crash on login", dao.getIssue(id)?.title)

        dao.update(dao.getIssue(id)!!.copy(status = IssueStatus.RESOLVED))
        assertEquals(IssueStatus.RESOLVED, dao.getIssue(id)?.status)

        dao.deleteById(id)
        assertNull(dao.getIssue(id))
    }

    @Test
    fun tombstonesAreHiddenButStillQueuedForSync() = runTest {
        val id = dao.insert(issue("c1", remoteId = "r1").copy(syncState = SyncState.SYNCED))
        dao.markPendingDelete(id, now = 5L)

        assertEquals(emptyList<IssueEntity>(), dao.observeVisibleIssues().first())
        assertEquals(listOf(id), dao.getPendingSync(maxAttempts = 5).map { it.localId })
    }

    @Test
    fun markSyncedIsRejectedWhenRowWasEditedDuringUpload() = runTest {
        val id = dao.insert(issue("c1", updatedAt = 1L))
        dao.update(dao.getIssue(id)!!.copy(title = "edited", updatedAt = 2L))

        assertEquals(0, dao.markSynced(id, remoteId = "r1", expectedUpdatedAt = 1L))
        assertEquals(SyncState.PENDING, dao.getIssue(id)?.syncState)
    }

    @Test
    fun parkedItemsAreExcludedUntilReset() = runTest {
        val id = dao.insert(issue("c1"))
        repeat(3) { dao.recordSyncFailure(id, "HTTP 500") }

        assertEquals(0, dao.getPendingSync(maxAttempts = 3).size)
        assertEquals(1, dao.observeFailedCount(maxAttempts = 3).first())

        dao.resetSyncAttempts()
        assertEquals(1, dao.getPendingSync(maxAttempts = 3).size)
    }

    @Test
    fun mergeRemoteSnapshotKeepsLocalEditsAndDropsRemotelyDeletedRows() = runTest {
        val pendingId = dao.insert(issue("c1", remoteId = "r1").copy(title = "local edit"))
        val syncedGoneId = dao.insert(issue("c2", remoteId = "r2").copy(syncState = SyncState.SYNCED))

        dao.mergeRemoteSnapshot(
            listOf(
                issue("c1", remoteId = "r1").copy(title = "server title", syncState = SyncState.SYNCED),
                issue("c3", remoteId = "r3").copy(syncState = SyncState.SYNCED),
            )
        )

        assertEquals("local edit", dao.getIssue(pendingId)?.title)
        assertNull(dao.getIssue(syncedGoneId))
        assertEquals("c3", dao.findByRemoteId("r3")?.clientId)
    }
}
