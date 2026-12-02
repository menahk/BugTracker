package com.example.bugtracker.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [IssueEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class BugTrackerDatabase : RoomDatabase() {

    abstract fun issueDao(): IssueDao

    companion object {
        private const val DB_NAME = "bug_tracker.db"

        fun create(context: Context): BugTrackerDatabase =
            Room.databaseBuilder(context.applicationContext, BugTrackerDatabase::class.java, DB_NAME)
                .build()
    }
}
