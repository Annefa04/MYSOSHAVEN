package com.example.mysoshaven.utils

import android.util.Log
import com.example.mysoshaven.network.SupabaseClient
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.put

/**
 * Records measurement data required for Scopus-quality evaluation:
 *
 *   A. Emergency Detection Performance  → DETECTION_TRIGGER, SOS_CONFIRMED, SOS_CANCELLED
 *   B. Alert Transmission & Latency     → ALERT_DISPATCHED, ALERT_RECEIVED
 *   B. GPS Accuracy                     → GPS_SAMPLE
 *
 * All writes are fire-and-forget on a dedicated IO scope so they never
 * block or delay the live SOS flow.
 *
 * Supabase table required:
 *   system_metrics (
 *     id            serial primary key,
 *     user_id       integer,
 *     event_type    text,
 *     scenario_type text,
 *     detection_time_ms  bigint,   -- T1: when anomaly was first detected
 *     latency_ms         bigint,   -- milliseconds since T1
 *     gps_accuracy_m     real,     -- FusedLocation accuracy in metres
 *     alert_delivered    boolean,
 *     created_at    timestamptz default now()
 *   )
 */
object MetricsLogger {

    // Event type constants — map directly to system_metrics.event_type
    const val EVENT_DETECTION_TRIGGER  = "DETECTION_TRIGGER"   // anomaly detected (T1)
    const val EVENT_SOS_CONFIRMED      = "SOS_CONFIRMED"        // countdown completed → TP
    const val EVENT_SOS_CANCELLED      = "SOS_CANCELLED"        // user cancelled       → FP
    const val EVENT_ALERT_DISPATCHED   = "ALERT_DISPATCHED"     // triggerSos sent (T2)
    const val EVENT_ALERT_RECEIVED     = "ALERT_RECEIVED"       // push / realtime received (T4)
    const val EVENT_GPS_SAMPLE         = "GPS_SAMPLE"           // periodic accuracy reading

    // Scenario labels — match SmartAlertEngine detection branches
    const val SCENARIO_FALL            = "FALL"
    const val SCENARIO_VEHICLE_CRASH   = "VEHICLE_CRASH"
    const val SCENARIO_HIGH_HR_PANIC   = "HIGH_HR_PANIC"
    const val SCENARIO_HIGH_HR         = "HIGH_HR"
    const val SCENARIO_LOW_HR          = "LOW_HR"
    const val SCENARIO_NIGHT_ACTIVITY  = "NIGHT_ACTIVITY"
    const val SCENARIO_INACTIVITY      = "INACTIVITY"
    const val SCENARIO_MANUAL          = "MANUAL"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // ── Public API ────────────────────────────────────────────────────────────

    /** T1 — anomaly first detected. Returns T1 epoch ms for downstream latency calc. */
    fun logDetection(userId: Int, scenario: String, gpsAccuracyM: Float? = null): Long {
        val t1 = System.currentTimeMillis()
        write(userId, EVENT_DETECTION_TRIGGER, scenario, t1, latencyMs = 0L, gpsAccuracyM = gpsAccuracyM)
        return t1
    }

    /** SOS confirmed (countdown finished, alert sent) → True Positive. */
    fun logSosConfirmed(userId: Int, scenario: String, t1Ms: Long) {
        write(userId, EVENT_SOS_CONFIRMED, scenario, t1Ms, latencyMs = System.currentTimeMillis() - t1Ms)
    }

    /** SOS cancelled by user → False Positive. */
    fun logSosCancelled(userId: Int, scenario: String, t1Ms: Long) {
        write(userId, EVENT_SOS_CANCELLED, scenario, t1Ms, latencyMs = System.currentTimeMillis() - t1Ms)
    }

    /** T2 — alert dispatched (triggerSos called). */
    fun logAlertDispatched(userId: Int, t1Ms: Long, delivered: Boolean) {
        write(userId, EVENT_ALERT_DISPATCHED, null, t1Ms,
            latencyMs = System.currentTimeMillis() - t1Ms, alertDelivered = delivered)
    }

    /** T4 — alert received on another device. */
    fun logAlertReceived(userId: Int) {
        write(userId, EVENT_ALERT_RECEIVED, null, System.currentTimeMillis(), latencyMs = 0L)
    }

    /** GPS accuracy sample — logged on every location update for metric B. */
    fun logGpsSample(userId: Int, accuracyM: Float) {
        write(userId, EVENT_GPS_SAMPLE, null, System.currentTimeMillis(), gpsAccuracyM = accuracyM)
    }

    // ── Internal write (fire-and-forget) ─────────────────────────────────────

    private fun write(
        userId: Int,
        eventType: String,
        scenario: String?,
        detectionTimeMs: Long,
        latencyMs: Long = 0L,
        gpsAccuracyM: Float? = null,
        alertDelivered: Boolean? = null
    ) {
        scope.launch {
            try {
                SupabaseClient.client.from("system_metrics").insert(
                    kotlinx.serialization.json.buildJsonObject {
                        put("user_id",           userId)
                        put("event_type",        eventType)
                        scenario?.let { put("scenario_type", it) }
                        put("detection_time_ms", detectionTimeMs)
                        put("latency_ms",        latencyMs)
                        gpsAccuracyM?.let  { put("gps_accuracy_m",  it) }
                        alertDelivered?.let { put("alert_delivered", it) }
                    }
                )
            } catch (e: Exception) {
                Log.w("MetricsLogger", "Failed to log $eventType: ${e.message}")
            }
        }
    }
}
