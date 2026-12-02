package com.example.bugtracker.ui

import androidx.annotation.ColorRes
import androidx.annotation.StringRes
import com.example.bugtracker.R
import com.example.bugtracker.data.local.IssueStatus
import com.example.bugtracker.data.local.Priority
import java.text.DateFormat
import java.util.Date

@get:StringRes
val Priority.labelRes: Int
    get() = when (this) {
        Priority.LOW -> R.string.priority_low
        Priority.MEDIUM -> R.string.priority_medium
        Priority.HIGH -> R.string.priority_high
        Priority.CRITICAL -> R.string.priority_critical
    }

@get:ColorRes
val Priority.colorRes: Int
    get() = when (this) {
        Priority.LOW -> R.color.priority_low
        Priority.MEDIUM -> R.color.priority_medium
        Priority.HIGH -> R.color.priority_high
        Priority.CRITICAL -> R.color.priority_critical
    }

@get:StringRes
val IssueStatus.labelRes: Int
    get() = when (this) {
        IssueStatus.OPEN -> R.string.status_open
        IssueStatus.IN_PROGRESS -> R.string.status_in_progress
        IssueStatus.RESOLVED -> R.string.status_resolved
        IssueStatus.CLOSED -> R.string.status_closed
    }

fun formatDate(epochMillis: Long): String =
    DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(epochMillis))
