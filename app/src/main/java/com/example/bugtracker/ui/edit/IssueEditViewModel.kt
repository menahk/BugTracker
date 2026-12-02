package com.example.bugtracker.ui.edit

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.bugtracker.BugTrackerApp
import com.example.bugtracker.data.IssueRepository
import com.example.bugtracker.data.local.IssueDraftEntity
import com.example.bugtracker.data.local.IssueDraftEntity.Companion.NEW_ISSUE_DRAFT_KEY
import com.example.bugtracker.data.local.IssueEntity
import com.example.bugtracker.data.local.IssueStatus
import com.example.bugtracker.data.local.Priority
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class IssueForm(
    val title: String = "",
    val description: String = "",
    val priority: Priority = Priority.MEDIUM,
    val status: IssueStatus = IssueStatus.OPEN,
)

data class EditUiState(
    val isLoading: Boolean = true,
    val isEditing: Boolean = false,
    val form: IssueForm = IssueForm(),
    /** Server-side state of the issue being edited (creation date, sync info). */
    val issue: IssueEntity? = null,
    val showTitleError: Boolean = false,
    val isSaving: Boolean = false,
)

sealed interface EditEvent {
    data object DraftRestored : EditEvent
    data object Finished : EditEvent
}

/**
 * Keeps an in-progress submission safe across every lifecycle event:
 *
 * - Rotation / configuration change: the ViewModel itself survives.
 * - Process death while in background: form fields mirrored in [SavedStateHandle].
 * - User leaves the screen / app is killed / crash: [persistDraft] (called from onStop) writes
 *   the form to the Room `issue_drafts` table; it is restored next time the screen opens.
 * - Save tapped and screen closed immediately: the repository performs the write in an
 *   application-scoped coroutine, so it completes even after this ViewModel is cleared, and the
 *   sync itself is handed to WorkManager which survives process death.
 */
class IssueEditViewModel(
    private val repository: IssueRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val issueId: Long? = savedStateHandle.get<Long>(IssueEditActivity.EXTRA_ISSUE_ID)
        ?.takeIf { it > 0 }
    private val draftKey: Long = issueId ?: NEW_ISSUE_DRAFT_KEY

    private val _state = MutableStateFlow(EditUiState(isEditing = issueId != null))
    val state: StateFlow<EditUiState> = _state.asStateFlow()

    private val _events = Channel<EditEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    /** True once the user changed something that isn't saved yet. */
    private var isDirty: Boolean
        get() = savedStateHandle[KEY_DIRTY] ?: false
        set(value) { savedStateHandle[KEY_DIRTY] = value }

    init {
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        val issue = issueId?.let { repository.getIssue(it) }
        val savedForm = restoreFormFromSavedState()
        val draft = if (savedForm == null) repository.getDraft(draftKey) else null

        val form = when {
            savedForm != null -> savedForm // process death / recreation
            draft != null -> IssueForm(draft.title, draft.description, draft.priority, draft.status)
            issue != null -> IssueForm(issue.title, issue.description, issue.priority, issue.status)
            else -> IssueForm()
        }
        if (draft != null) {
            isDirty = true
            _events.send(EditEvent.DraftRestored)
        }
        mirrorToSavedState(form)
        _state.update { it.copy(isLoading = false, form = form, issue = issue) }
    }

    // ---- Form input ------------------------------------------------------------------------

    fun onTitleChanged(value: String) = updateForm { it.copy(title = value) }
    fun onDescriptionChanged(value: String) = updateForm { it.copy(description = value) }
    fun onPriorityChanged(value: Priority) = updateForm { it.copy(priority = value) }
    fun onStatusChanged(value: IssueStatus) = updateForm { it.copy(status = value) }

    private inline fun updateForm(transform: (IssueForm) -> IssueForm) {
        val current = _state.value
        if (current.isLoading) return
        val newForm = transform(current.form)
        if (newForm == current.form) return
        isDirty = true
        mirrorToSavedState(newForm)
        _state.update {
            it.copy(form = newForm, showTitleError = it.showTitleError && newForm.title.isBlank())
        }
    }

    // ---- Actions ---------------------------------------------------------------------------

    fun save() {
        val current = _state.value
        if (current.isLoading || current.isSaving) return // ignore double taps
        val form = current.form.copy(title = current.form.title.trim(), description = current.form.description.trim())
        if (form.title.isEmpty()) {
            _state.update { it.copy(showTitleError = true) }
            return
        }
        _state.update { it.copy(isSaving = true) }
        viewModelScope.launch {
            if (issueId == null) {
                repository.createIssue(form.title, form.description, form.priority, form.status)
            } else {
                repository.updateIssue(issueId, form.title, form.description, form.priority, form.status)
            }
            isDirty = false
            _events.send(EditEvent.Finished)
        }
    }

    fun delete() {
        val id = issueId ?: return
        isDirty = false
        _state.update { it.copy(isSaving = true) }
        viewModelScope.launch {
            repository.deleteIssue(id)
            _events.send(EditEvent.Finished)
        }
    }

    fun discardDraft() {
        isDirty = false
        viewModelScope.launch {
            repository.discardDraft(draftKey)
            _events.send(EditEvent.Finished)
        }
    }

    /**
     * Called from onStop(). Writes unsaved input to Room. Skipped while a submission is in
     * flight so a stale draft can't be resurrected after the issue was saved.
     */
    fun persistDraft() {
        val current = _state.value
        if (!isDirty || current.isLoading || current.isSaving) return
        val form = current.form
        viewModelScope.launch {
            repository.saveDraft(
                IssueDraftEntity(
                    draftKey = draftKey,
                    title = form.title,
                    description = form.description,
                    priority = form.priority,
                    status = form.status,
                    savedAt = 0, // stamped by the repository
                )
            )
        }
    }

    // ---- SavedStateHandle mirroring -------------------------------------------------------

    private fun mirrorToSavedState(form: IssueForm) {
        savedStateHandle[KEY_TITLE] = form.title
        savedStateHandle[KEY_DESCRIPTION] = form.description
        savedStateHandle[KEY_PRIORITY] = form.priority.name
        savedStateHandle[KEY_STATUS] = form.status.name
    }

    private fun restoreFormFromSavedState(): IssueForm? {
        val title = savedStateHandle.get<String>(KEY_TITLE) ?: return null
        return IssueForm(
            title = title,
            description = savedStateHandle[KEY_DESCRIPTION] ?: "",
            priority = savedStateHandle.get<String>(KEY_PRIORITY)
                ?.let { runCatching { Priority.valueOf(it) }.getOrNull() } ?: Priority.MEDIUM,
            status = savedStateHandle.get<String>(KEY_STATUS)
                ?.let { runCatching { IssueStatus.valueOf(it) }.getOrNull() } ?: IssueStatus.OPEN,
        )
    }

    companion object {
        private const val KEY_TITLE = "form_title"
        private const val KEY_DESCRIPTION = "form_description"
        private const val KEY_PRIORITY = "form_priority"
        private const val KEY_STATUS = "form_status"
        private const val KEY_DIRTY = "form_dirty"

        val Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as BugTrackerApp).container
                IssueEditViewModel(container.issueRepository, createSavedStateHandle())
            }
        }
    }
}
