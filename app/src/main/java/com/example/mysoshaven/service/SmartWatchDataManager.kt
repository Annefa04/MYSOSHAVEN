package com.example.mysoshaven.service

import android.content.Context
import android.util.Log
import com.example.mysoshaven.repository.BiometricRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object SmartWatchDataManager {
    private const val TAG = "SmartWatchDataManager"
    private const val ALERT_COOLDOWN_MS = 10_000L

    private val repository = BiometricRepository()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var lastAlertTime = 0L

    // Latest readings held in memory — real watch updates these continuously
    @Volatile var latestHeartRate: Int? = null
    @Volatile var latestAcceleration: Double? = null
    @Volatile var latestFallDetected: Boolean = false

    /**
     * Called by SmartWatchReceiver whenever the watch sends new sensor data.
     * Also called by ADB broadcast for demo purposes.
     */
    fun ingest(
        context: Context,
        userId: Int,
        heartRate: Int?,
        acceleration: Double?,
        motionStatus: String?,
        fallDetected: Boolean
    ) {
        Log.d(TAG, "Watch data received — HR=$heartRate, ACC=$acceleration, MOTION=$motionStatus, FALL=$fallDetected")

        // Update in-memory state
        heartRate?.let    { latestHeartRate = it }
        acceleration?.let { latestAcceleration = it }
        if (fallDetected) latestFallDetected = true

        // Upload to Supabase for history
        scope.launch {
            try {
                repository.syncBiometricData(userId, heartRate, acceleration, motionStatus, fallDetected)
            } catch (e: Exception) {
                Log.e(TAG, "Biometric sync failed", e)
            }
        }

        // Run through SmartAlertEngine (with cooldown to avoid repeated triggers)
        val now = System.currentTimeMillis()
        if (now - lastAlertTime < ALERT_COOLDOWN_MS) return
        lastAlertTime = now

        val triggered = SmartAlertEngine.processTelemetry(
            context, userId, heartRate, acceleration, motionStatus ?: "STILL", fallDetected
        )

        if (triggered) {
            latestFallDetected = false // reset after alert fires
        }
    }
}
