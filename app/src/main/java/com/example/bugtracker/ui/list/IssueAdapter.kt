package com.example.bugtracker.ui.list

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.bugtracker.R
import com.example.bugtracker.data.IssueRepository
import com.example.bugtracker.data.local.IssueEntity
import com.example.bugtracker.data.local.SyncState
import com.example.bugtracker.databinding.ItemIssueBinding
import com.example.bugtracker.ui.colorRes
import com.example.bugtracker.ui.formatDate
import com.example.bugtracker.ui.labelRes

class IssueAdapter(
    private val onClick: (IssueEntity) -> Unit,
) : ListAdapter<IssueEntity, IssueAdapter.ViewHolder>(Diff) {

    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long = getItem(position).localId

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
        ViewHolder(ItemIssueBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: ViewHolder, position: Int) = holder.bind(getItem(position))

    inner class ViewHolder(private val binding: ItemIssueBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(issue: IssueEntity) = with(binding) {
            val context = root.context
            title.text = issue.title
            description.text = issue.description
            description.isVisible = issue.description.isNotBlank()
            priority.setText(issue.priority.labelRes)
            priority.setTextColor(ContextCompat.getColor(context, issue.priority.colorRes))
            status.text = "· ${context.getString(issue.status.labelRes)}"
            createdAt.text = context.getString(R.string.created_on, formatDate(issue.createdAt))

            val failed = issue.syncAttempts >= IssueRepository.MAX_ITEM_ATTEMPTS
            syncBadge.isVisible = issue.syncState != SyncState.SYNCED
            syncBadge.setText(if (failed) R.string.badge_failed else R.string.badge_pending)

            root.setOnClickListener { onClick(issue) }
        }
    }

    private object Diff : DiffUtil.ItemCallback<IssueEntity>() {
        override fun areItemsTheSame(old: IssueEntity, new: IssueEntity) = old.localId == new.localId
        override fun areContentsTheSame(old: IssueEntity, new: IssueEntity) = old == new
    }
}
