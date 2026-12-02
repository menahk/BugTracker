package com.example.bugtracker

import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.example.bugtracker.databinding.ActivityMainBinding
import com.example.bugtracker.sync.SyncStatus
import com.example.bugtracker.ui.edit.IssueEditActivity
import com.example.bugtracker.ui.list.IssueAdapter
import com.example.bugtracker.ui.list.IssueListViewModel
import com.example.bugtracker.ui.list.SyncBannerState
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch

/** Issue list: read + delete (swipe, with undo) and entry point for create/update. */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val viewModel: IssueListViewModel by viewModels { IssueListViewModel.Factory }
    private val adapter = IssueAdapter(onClick = { startActivity(IssueEditActivity.intent(this, it.localId)) })

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.main) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        setSupportActionBar(binding.toolbar)

        binding.issueList.adapter = adapter
        attachSwipeToDelete()
        binding.fabNewIssue.setOnClickListener { startActivity(IssueEditActivity.intent(this)) }
        binding.syncBannerRetry.setOnClickListener { viewModel.retryFailed() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.issues.collect { issues ->
                        if (issues == null) return@collect
                        adapter.submitList(issues)
                        binding.emptyView.isVisible = issues.isEmpty()
                    }
                }
                launch { viewModel.syncBanner.collect(::renderSyncBanner) }
            }
        }
    }

    override fun onCreateOptionsMenu(menu: android.view.Menu): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)
        return true
    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean =
        if (item.itemId == R.id.action_sync_now) {
            viewModel.syncNow(); true
        } else super.onOptionsItemSelected(item)

    private fun renderSyncBanner(state: SyncBannerState) = with(binding) {
        val text: String? = when {
            state.failedCount > 0 ->
                resources.getQuantityString(R.plurals.sync_failed, state.failedCount, state.failedCount)
            state.status == SyncStatus.RUNNING && state.pendingCount > 0 -> getString(R.string.sync_running)
            state.status == SyncStatus.WAITING_RETRY && state.pendingCount > 0 ->
                getString(R.string.sync_waiting_retry, state.pendingCount)
            state.pendingCount > 0 ->
                resources.getQuantityString(R.plurals.sync_pending, state.pendingCount, state.pendingCount)
            else -> null
        }
        syncBanner.isVisible = text != null
        syncBannerText.text = text
        syncBannerRetry.isVisible = state.failedCount > 0
    }

    private fun attachSwipeToDelete() {
        val callback = object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.START or ItemTouchHelper.END) {
            override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder) = false

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                val issue = adapter.currentList.getOrNull(viewHolder.bindingAdapterPosition) ?: return
                viewModel.delete(issue)
                Snackbar.make(binding.main, R.string.issue_deleted, Snackbar.LENGTH_LONG)
                    .setAnchorView(binding.fabNewIssue)
                    .setAction(R.string.undo) { viewModel.undoDelete(issue) }
                    .show()
            }
        }
        ItemTouchHelper(callback).attachToRecyclerView(binding.issueList)
    }
}
