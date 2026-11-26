package com.example.mysoshaven.service

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.mysoshaven.utils.SessionManager

/**
 * Runs every 15 minutes via WorkManager.
 * Reads the latest heart rate and step count from Health Connect (synced by Mi Fitness),
 * then feeds the data into SmartWatchDataManager → BiometricRepository + SmartAlertEngine.
 */
class HealthConnectWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    companion object {
        private const val TAG = "HealthConnectWorker"
        const val WORK_NAME = "health_connect_poll"
    }

    override suspend fun doWork(): Result {
        val manager = HealthConnectManager(applicationContext)

        if (!manager.isAvailable()) {
            Log.w(TAG, "Health Connect not available on this device")
            return Result.success()
        }

        if (!manager.hasAllPermissions()) {
            Log.w(TAG, "Health Connect permissions not granted — skipping poll")
            return Result.success()
        }

        val userId = SessionManager(applicationContext).getUserId()
        if (userId == -1) {
            Log.w(TAG, "No logged-in user — skipping poll")
            return Result.success()
        }

        return try {
            val heartRate    = manager.readLatestHeartRate()
            val steps        = manager.readStepsLastFiveMinutes()
            val motionStatus = manager.deriveMotionStatus(steps)

            Log.d(TAG, "Poll → HR=$heartRate BPM | steps(5min)=$steps | motion=$motionStatus")

            SmartWatchDataManager.ingest(
                context      = applicationContext,
                userId       = userId,
                heartRate    = heartRate,
                acceleration = null,
                motionStatus = motionStatus,
                fallDetected = false
            )

            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Worker error — will retry", e)
            Result.retry()
        }
    }
}
