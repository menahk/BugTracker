package com.example.bugtracker.data.local

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [IssueEntity::class, IssueDraftEntity::class],
    version = 2,
    exportSchema = true,
    autoMigrations = [
        // v2: adds the issue_drafts table.
        AutoMigration(from = 1, to = 2),
    ],
)
abstract class BugTrackerDatabase : RoomDatabase() {

    abstract fun issueDao(): IssueDao

    abstract fun draftDao(): IssueDraftDao

    companion object {
        private const val DB_NAME = "bug_tracker.db"

        fun create(context: Context): BugTrackerDatabase =
            Room.databaseBuilder(context.applicationContext, BugTrackerDatabase::class.java, DB_NAME)
                .build()
    }
}
