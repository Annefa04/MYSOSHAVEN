package com.example.mysoshaven.service

import android.content.Context
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Instant
import java.time.temporal.ChronoUnit

class HealthConnectManager(private val context: Context) {

    companion object {
        private const val TAG = "HealthConnectManager"

        val PERMISSIONS = setOf(
            HealthPermission.getReadPermission(HeartRateRecord::class),
            HealthPermission.getReadPermission(StepsRecord::class),
        )
    }

    private val client by lazy { HealthConnectClient.getOrCreate(context) }

    fun isAvailable(): Boolean =
        HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

    suspend fun hasAllPermissions(): Boolean = try {
        client.permissionController.getGrantedPermissions().containsAll(PERMISSIONS)
    } catch (e: Exception) {
        Log.e(TAG, "Permission check failed", e)
        false
    }

    /**
     * Returns all heart rate samples from the last [minutes] minutes as (epochMs, bpm) pairs,
     * sorted oldest→newest. Used to populate the chart.
     */
    suspend fun readHeartRateHistory(minutes: Long = 60): List<Pair<Long, Int>> = try {
        val now = Instant.now()
        val response = client.readRecords(
            ReadRecordsRequest(
                HeartRateRecord::class,
                timeRangeFilter = TimeRangeFilter.between(now.minus(minutes, ChronoUnit.MINUTES), now)
            )
        )
        response.records
            .flatMap { record -> record.samples.map { it.time.toEpochMilli() to it.beatsPerMinute.toInt() } }
            .sortedBy { it.first }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to read heart rate history", e)
        emptyList()
    }

    /** Returns the most recent heart rate sample from the last hour, or null if unavailable. */
    suspend fun readLatestHeartRate(): Int? = try {
        val now = Instant.now()
        val response = client.readRecords(
            ReadRecordsRequest(
                HeartRateRecord::class,
                timeRangeFilter = TimeRangeFilter.between(now.minus(1, ChronoUnit.HOURS), now)
            )
        )
        response.records.lastOrNull()?.samples?.lastOrNull()?.beatsPerMinute?.toInt()
    } catch (e: Exception) {
        Log.e(TAG, "Failed to read heart rate", e)
        null
    }

    /** Returns step count over the last 5 minutes to derive motion status. */
    suspend fun readStepsLastFiveMinutes(): Long = try {
        val now = Instant.now()
        val response = client.readRecords(
            ReadRecordsRequest(
                StepsRecord::class,
                timeRangeFilter = TimeRangeFilter.between(now.minus(5, ChronoUnit.MINUTES), now)
            )
        )
        response.records.sumOf { it.count }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to read steps", e)
        0L
    }

    /**
     * Converts a 5-minute step count into a motion status string
     * compatible with SmartWatchDataManager / SmartAlertEngine.
     *
     * Thresholds:
     *   > 400 steps (~80+/min average) → RUNNING
     *   > 100 steps (~20+/min average) → WALKING
     *   ≤ 100                          → STILL
     */
    fun deriveMotionStatus(stepsInFiveMin: Long): String = when {
        stepsInFiveMin > 400 -> "RUNNING"
        stepsInFiveMin > 100 -> "WALKING"
        else                 -> "STILL"
    }
}
