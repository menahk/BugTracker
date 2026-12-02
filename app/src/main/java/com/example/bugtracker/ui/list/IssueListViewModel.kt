package com.example.bugtracker.ui.list

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.bugtracker.BugTrackerApp
import com.example.bugtracker.data.IssueRepository
import com.example.bugtracker.data.local.IssueEntity
import com.example.bugtracker.sync.SyncScheduler
import com.example.bugtracker.sync.SyncStatus
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SyncBannerState(
    val pendingCount: Int = 0,
    val failedCount: Int = 0,
    val status: SyncStatus = SyncStatus.IDLE,
)

class IssueListViewModel(
    private val repository: IssueRepository,
    private val syncScheduler: SyncScheduler,
) : ViewModel() {

    /** null until Room emits the first time, so the UI doesn't flash the empty state. */
    val issues: StateFlow<List<IssueEntity>?> = repository.observeIssues()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val syncBanner: StateFlow<SyncBannerState> = combine(
        repository.observePendingCount(),
        repository.observeFailedCount(),
        syncScheduler.observeStatus(),
    ) { pending, failed, status -> SyncBannerState(pending, failed, status) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SyncBannerState())

    fun delete(issue: IssueEntity) {
        viewModelScope.launch { repository.deleteIssue(issue.localId) }
    }

    fun undoDelete(issue: IssueEntity) {
        viewModelScope.launch { repository.restoreIssue(issue) }
    }

    fun syncNow() = syncScheduler.syncNow()

    fun retryFailed() {
        viewModelScope.launch { repository.retryFailedSyncs() }
    }

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as BugTrackerApp).container
                IssueListViewModel(container.issueRepository, container.syncScheduler)
            }
        }
    }
}
