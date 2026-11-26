package com.example.mysoshaven.repository

import com.example.mysoshaven.data.model.BiometricData
import com.example.mysoshaven.network.SupabaseClient
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.put

class BiometricRepository {
    private val client = SupabaseClient.client

    /**
     * Returns the most recent heart_rate value per user for the given list of user IDs.
     * Looks back up to 6 hours to bound the result set.
     */
    suspend fun fetchLatestHeartRates(userIds: List<Int>): Result<Map<Int, Int?>> {
        return withContext(Dispatchers.IO) {
            try {
                if (userIds.isEmpty()) return@withContext Result.success(emptyMap())
                val cutoff = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault())
                    .format(java.util.Date(System.currentTimeMillis() - 6 * 3_600_000L))
                val records = client.from("biometric_data")
                    .select {
                        filter {
                            isIn("user_id", userIds)
                            gte("recorded_time", cutoff)
                        }
                    }
                    .decodeList<BiometricData>()
                // Sort newest first, then keep only the first record per user
                val sorted = records.sortedByDescending { it.recordedTime }
                val latest = mutableMapOf<Int, Int?>()
                sorted.forEach { rec ->
                    if (!latest.containsKey(rec.userId)) {
                        latest[rec.userId] = rec.heartRate
                    }
                }
                Result.success(latest)
            } catch (e: Exception) {
                android.util.Log.e("BiometricRepository", "❌ fetchLatestHeartRates failed", e)
                Result.failure(e)
            }
        }
    }

    /**
     * Uploads the latest biometric data record from the smartwatch.
     */
    suspend fun syncBiometricData(userId: Int, heartRate: Int?, acceleration: Double?, motionStatus: String?, fallDetected: Boolean): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                val currentTimestamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
                
                android.util.Log.d("BiometricRepository", "🩺 Syncing biometrics for User $userId at $currentTimestamp")
                
                client.from("biometric_data").insert(
                    kotlinx.serialization.json.buildJsonObject {
                        put("user_id", userId)
                        put("heart_rate", heartRate)
                        put("acceleration", acceleration)
                        put("motion_status", motionStatus)
                        put("fall_detected", fallDetected)
                        put("recorded_time", currentTimestamp)
                    }
                )
                
                android.util.Log.d("BiometricRepository", "✅ Biometrics sync success")
                Result.success(Unit)
            } catch (e: Exception) {
                android.util.Log.e("BiometricRepository", "❌ Biometrics sync failed", e)
                Result.failure(e)
            }
        }
    }
}
