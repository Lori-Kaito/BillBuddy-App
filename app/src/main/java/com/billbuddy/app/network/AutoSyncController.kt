package com.billbuddy.app.network

import android.app.Activity
import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Bundle
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

object AutoSyncController {

    private const val PERIODIC_WORK_NAME = "billbuddy_periodic_background_sync"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var appContext: Context? = null
    private var startedActivities = 0
    private var pollingJob: Job? = null
    private var debounceJob: Job? = null

    @Volatile
    private var isSyncRunning = false

    fun init(application: Application) {
        if (appContext != null) return
        val ctx = application.applicationContext
        appContext = ctx

        // 1. Track foreground/background state across all Activities
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                val wasBackground = startedActivities == 0
                startedActivities++
                if (wasBackground) {
                    startForegroundLoop()
                    triggerImmediateSync()
                }
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                if (startedActivities == 0) {
                    stopForegroundLoop()
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })

        // 2. Auto-sync as soon as internet reconnects
        registerNetworkCallback(ctx)

        // 3. Schedule periodic background sync when the app is closed
        scheduleBackgroundSync(ctx)
    }

    private fun scheduleBackgroundSync(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val periodicRequest = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            periodicRequest
        )
    }

    /** Call this right after any local Room insert, update, or delete */
    fun triggerDebouncedSync(delayMs: Long = 600L) {
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(delayMs)
            runSyncOnce()
        }
    }

    fun triggerImmediateSync() {
        scope.launch {
            runSyncOnce()
        }
    }

    suspend fun syncNowFromWorker(context: Context): Result<Int> {
        val prefs = SyncPrefs(context)
        if (!prefs.isPaired) return Result.success(0)
        if (isSyncRunning) return Result.success(0)

        isSyncRunning = true
        return try {
            SyncManager(context).syncNow()
        } finally {
            isSyncRunning = false
        }
    }

    private fun startForegroundLoop() {
        if (pollingJob?.isActive == true) return
        pollingJob = scope.launch {
            while (isActive) {
                delay(8_000L)
                runSyncOnce()
            }
        }
    }

    private fun stopForegroundLoop() {
        pollingJob?.cancel()
        pollingJob = null
    }

    private suspend fun runSyncOnce() {
        val ctx = appContext ?: return
        val prefs = SyncPrefs(ctx)
        if (!prefs.isPaired || isSyncRunning) return

        isSyncRunning = true
        try {
            SyncManager(ctx).syncNow()
        } finally {
            isSyncRunning = false
        }
    }

    private fun registerNetworkCallback(context: Context) {
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()

            cm.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (startedActivities > 0) {
                        triggerDebouncedSync(1_000L)
                    }
                }
            })
        } catch (_: Exception) {
        }
    }
}