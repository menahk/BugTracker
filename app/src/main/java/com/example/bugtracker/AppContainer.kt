package com.example.bugtracker

import android.content.Context
import androidx.work.WorkManager
import com.example.bugtracker.data.IssueRepository
import com.example.bugtracker.data.local.BugTrackerDatabase
import com.example.bugtracker.data.remote.NetworkModule
import com.example.bugtracker.sync.SyncScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Manual dependency container, created once per process by [BugTrackerApp]. */
class AppContainer(context: Context) {

    /** Lives as long as the process; used for writes that must outlive a screen. */
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val database: BugTrackerDatabase = BugTrackerDatabase.create(context)

    val syncScheduler = SyncScheduler(WorkManager.getInstance(context))

    val issueRepository = IssueRepository(
        dao = database.issueDao(),
        draftDao = database.draftDao(),
        api = NetworkModule.createIssueApi(),
        syncRequester = syncScheduler,
        externalScope = applicationScope,
    )
}
