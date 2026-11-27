package com.example.widget.worker

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.config.DaraeiConfig
import com.example.widget.repository.DaraeiWidgetRepository
import com.example.widget.repository.WidgetSyncOutcome
import java.util.concurrent.TimeUnit

/**
 * Battery-conscious WorkManager worker that updates Daraei Glance widgets in the background
 * roughly every 20 minutes (and on-demand when the user taps manual refresh), with honest
 * retry/failure reporting on transient network or server errors.
 */
class DaraeiWidgetSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val repository = DaraeiWidgetRepository(applicationContext)
        return when (repository.syncFromBackend()) {
            WidgetSyncOutcome.Success,
            WidgetSyncOutcome.AuthCleared -> Result.success()
            is WidgetSyncOutcome.TransientFailure -> {
                if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
                    Result.retry()
                } else {
                    Result.failure()
                }
            }
        }
    }

    companion object {
        private const val PERIODIC_WORK_NAME = "daraei_periodic_widget_sync"
        private const val IMMEDIATE_WORK_NAME = "daraei_immediate_widget_sync"
        private const val MAX_RETRY_ATTEMPTS = 3

        fun schedulePeriodicSync(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()

            val request = PeriodicWorkRequestBuilder<DaraeiWidgetSyncWorker>(
                DaraeiConfig.WIDGET_SYNC_INTERVAL_MINUTES,
                TimeUnit.MINUTES,
            )
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }

        fun enqueueImmediateSync(context: Context) {
            val request = OneTimeWorkRequestBuilder<DaraeiWidgetSyncWorker>()
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15L, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                IMMEDIATE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }
    }
}
