package com.billbuddy.app.network

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class SyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val prefs = SyncPrefs(applicationContext)
        if (!prefs.isPaired) {
            return Result.success()
        }

        val syncResult = AutoSyncController.syncNowFromWorker(applicationContext)
        return when {
            syncResult.isSuccess -> Result.success()
            runAttemptCount < 3 -> Result.retry()
            else -> Result.failure()
        }
    }
}