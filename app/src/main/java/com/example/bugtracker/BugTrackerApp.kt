package com.example.bugtracker

import android.app.Application

class BugTrackerApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.syncScheduler.schedulePeriodicSync()
        // Flush anything left in the queue from a previous session (e.g. app was killed offline).
        container.syncScheduler.requestSync()
    }
}
