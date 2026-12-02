package com.example.bugtracker.ui.edit

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.bugtracker.R
import com.example.bugtracker.data.local.IssueStatus
import com.example.bugtracker.data.local.Priority
import com.example.bugtracker.data.local.SyncState
import com.example.bugtracker.databinding.ActivityIssueEditBinding
import com.example.bugtracker.ui.formatDate
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch

/** Create / update screen for a single issue. */
class IssueEditActivity : AppCompatActivity() {

    private lateinit var binding: ActivityIssueEditBinding
    private val viewModel: IssueEditViewModel by viewModels { IssueEditViewModel.Factory }

    /** Form views are filled from the ViewModel once per Activity instance. */
    private var formBound = false
    private var suppressCallbacks = false

    private val priorityChips by lazy {
        mapOf(
            Priority.LOW to R.id.chipPriorityLow,
            Priority.MEDIUM to R.id.chipPriorityMedium,
            Priority.HIGH to R.id.chipPriorityHigh,
            Priority.CRITICAL to R.id.chipPriorityCritical,
        )
    }
    private val statusChips by lazy {
        mapOf(
            IssueStatus.OPEN to R.id.chipStatusOpen,
            IssueStatus.IN_PROGRESS to R.id.chipStatusInProgress,
            IssueStatus.RESOLVED to R.id.chipStatusResolved,
            IssueStatus.CLOSED to R.id.chipStatusClosed,
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityIssueEditBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.main) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        setSupportActionBar(binding.toolbar)
        binding.toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }

        wireInputs()
        binding.saveButton.setOnClickListener { viewModel.save() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.state.collect(::render) }
                launch {
                    viewModel.events.collect { event ->
                        when (event) {
                            EditEvent.Finished -> finish()
                            EditEvent.DraftRestored ->
                                Snackbar.make(binding.main, R.string.draft_restored, Snackbar.LENGTH_LONG)
                                    .setAnchorView(binding.saveButton)
                                    .setAction(R.string.discard) { viewModel.discardDraft() }
                                    .show()
                        }
                    }
                }
            }
        }
    }

    override fun onStop() {
        // Leaving the screen (home, back, another app, rotation): keep the user's typing.
        viewModel.persistDraft()
        super.onStop()
    }

    private fun wireInputs() = with(binding) {
        titleInput.doAfterTextChanged { if (!suppressCallbacks) viewModel.onTitleChanged(it.toString()) }
        descriptionInput.doAfterTextChanged {
            if (!suppressCallbacks) viewModel.onDescriptionChanged(it.toString())
        }
        priorityGroup.setOnCheckedStateChangeListener { _, ids ->
            if (suppressCallbacks) return@setOnCheckedStateChangeListener
            priorityChips.entries.firstOrNull { it.value == ids.firstOrNull() }
                ?.let { viewModel.onPriorityChanged(it.key) }
        }
        statusGroup.setOnCheckedStateChangeListener { _, ids ->
            if (suppressCallbacks) return@setOnCheckedStateChangeListener
            statusChips.entries.firstOrNull { it.value == ids.firstOrNull() }
                ?.let { viewModel.onStatusChanged(it.key) }
        }
    }

    private fun render(state: EditUiState) = with(binding) {
        supportActionBar?.setTitle(if (state.isEditing) R.string.title_edit_issue else R.string.title_new_issue)
        progress.isVisible = state.isLoading || state.isSaving
        saveButton.isEnabled = !state.isLoading && !state.isSaving
        titleLayout.error = if (state.showTitleError) getString(R.string.error_title_required) else null

        if (!state.isLoading && !formBound) {
            suppressCallbacks = true
            titleInput.setText(state.form.title)
            titleInput.setSelection(titleInput.length())
            descriptionInput.setText(state.form.description)
            priorityGroup.check(priorityChips.getValue(state.form.priority))
            statusGroup.check(statusChips.getValue(state.form.status))
            suppressCallbacks = false
            formBound = true
        }

        val issue = state.issue
        createdAt.isVisible = issue != null
        if (issue != null) createdAt.text = getString(R.string.created_on, formatDate(issue.createdAt))
        syncInfo.isVisible = issue != null && issue.syncState != SyncState.SYNCED
        syncInfo.text = when {
            issue == null -> null
            issue.lastSyncError != null && issue.syncAttempts > 0 ->
                getString(R.string.sync_info_error, issue.lastSyncError)
            else -> getString(R.string.sync_info_pending)
        }
        invalidateOptionsMenu()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_edit, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        menu.findItem(R.id.action_delete)?.isVisible = viewModel.state.value.isEditing
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        R.id.action_delete -> {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.delete_issue_title)
                .setMessage(R.string.delete_issue_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.action_delete) { _, _ -> viewModel.delete() }
                .show()
            true
        }
        R.id.action_discard_draft -> {
            viewModel.discardDraft(); true
        }
        else -> super.onOptionsItemSelected(item)
    }

    companion object {
        const val EXTRA_ISSUE_ID = "issue_id"

        fun intent(context: Context, issueId: Long? = null): Intent =
            Intent(context, IssueEditActivity::class.java).apply {
                if (issueId != null) putExtra(EXTRA_ISSUE_ID, issueId)
            }
    }
}
