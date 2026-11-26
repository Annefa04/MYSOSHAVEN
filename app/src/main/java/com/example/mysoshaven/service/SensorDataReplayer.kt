package com.example.mysoshaven.service

import android.util.Log
import android.content.Context
import com.example.mysoshaven.utils.AccelReading
import com.example.mysoshaven.utils.SensorTelemetryBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Replays pre-recorded sensor sequences through SmartAlertEngine.
 *
 * Dataset sources:
 *  - SisFall  : Sucerquia et al., Sensors 2017, DOI:10.3390/s17010198
 *  - MobiAct  : Vavoulas et al., ICT4AgeingWell 2016, DOI:10.5220/0005792800750085
 *  - MIT-BIH  : Moody & Mark, IEEE EMBS 2001, DOI:10.1109/51.932724
 *  - GeoLife  : Zheng et al., IEEE TMC 2010 (speed thresholds)
 *
 * Each Pair is (delayMs, value) where value is:
 *   - acceleration sequences  → m/s²  (magnitude √x²+y²+z²)
 *   - heart rate sequences    → BPM
 */
object SensorDataReplayer {
    private const val TAG = "SensorDataReplayer"

    // ─── ACCELERATION SEQUENCES ──────────────────────────────────────────────

    /**
     * Vehicle crash — MobiAct "CAR + sudden brake/collision" shape, rescaled so the
     * impact peak crosses the real-world ~4g (39.2 m/s²) automotive crash-detection
     * threshold instead of MobiAct's own pocketed-phone mean (20.5 m/s²).
     */
    private val CRASH_SEQUENCE = listOf(
        Pair(0L,    1.2),   // normal driving vibration
        Pair(200L,  2.1),
        Pair(200L,  1.8),
        Pair(200L,  3.4),   // road bump
        Pair(200L,  5.2),
        Pair(150L,  10.0),  // braking begins
        Pair(100L,  16.5),  // hard brake
        Pair(80L,   42.0),  // IMPACT → triggers crash detection (≥ 39.2 m/s² / 4g)
        Pair(80L,   30.0),  // secondary shock
        Pair(100L,  15.0),
        Pair(150L,  6.4),   // settling
        Pair(200L,  3.1),
        Pair(300L,  1.5),
        Pair(500L,  0.8)    // post-crash stillness
    )

    /**
     * Forward fall — SisFall dataset type F01 (forward fall from standing).
     * Walking → stumble → free-fall → ground impact → no response.
     * Impact peak 27.4 m/s² within SisFall forward-fall range (23–38 m/s²).
     */
    private val FALL_SEQUENCE = listOf(
        Pair(0L,    3.2),   // walking (SisFall walking class: 3–6 m/s²)
        Pair(200L,  4.1),
        Pair(200L,  3.8),
        Pair(150L,  6.5),   // stumble / loss of balance
        Pair(100L,  11.2),  // falling phase (SisFall free-fall: 8–18 m/s²)
        Pair(80L,   18.6),
        Pair(60L,   27.4),  // IMPACT → "Critical Fall Detected" (≥ 25 m/s²)
        Pair(80L,   22.1),  // bounce / secondary impact
        Pair(100L,  14.3),
        Pair(150L,  7.2),   // initial response motion
        Pair(200L,  2.8),
        Pair(300L,  0.9),
        Pair(500L,  0.4)    // person still / no response
    )

    // ─── HEART RATE SEQUENCES ─────────────────────────────────────────────────

    /**
     * Panic / assault scenario — MIT-BIH extreme tachycardia pattern.
     * Resting HR → sudden spike to 190 BPM (> PANIC_HEART_RATE_BPM=185).
     * Simulates someone being chased or physically assaulted while STILL.
     */
    private val PANIC_HR_SEQUENCE = listOf(
        Pair(0L,    72),    // normal resting HR (MIT-BIH sinus rhythm avg: 60–80 BPM)
        Pair(1000L, 85),
        Pair(800L,  98),
        Pair(600L,  118),   // stress begins
        Pair(500L,  141),
        Pair(400L,  163),   // HIGH_HEART_RATE_BPM threshold (160)
        Pair(300L,  178),
        Pair(200L,  190),   // PANIC threshold exceeded (185+) → triggers alert
        Pair(300L,  188),
        Pair(500L,  192)
    )

    /**
     * Low heart rate / unconscious scenario — MIT-BIH bradycardia pattern.
     * Normal HR → gradual drop to 32 BPM (< LOW_HEART_RATE_BPM=40).
     * Simulates fainting, cardiac event, or drug/assault incapacitation.
     */
    private val LOW_HR_SEQUENCE = listOf(
        Pair(0L,    68),    // normal resting HR
        Pair(1000L, 58),
        Pair(1000L, 51),
        Pair(1000L, 47),
        Pair(800L,  43),
        Pair(800L,  38),    // LOW threshold crossed (< 40 BPM) → triggers alert
        Pair(600L,  35),
        Pair(600L,  32)
    )

    /**
     * Night abnormal activity — running with high HR after midnight.
     * Simulates midnight chase / domestic violence escape scenario.
     * Based on MIT-BIH exertion tachycardia + night-time risk factor.
     */
    private val NIGHT_CHASE_SEQUENCE = listOf(
        Pair(0L,    95),    // elevated but not alarming
        Pair(800L,  112),
        Pair(600L,  131),
        Pair(400L,  148),
        Pair(300L,  158),
        Pair(200L,  167),   // HIGH_HEART_RATE_BPM at night while RUNNING → triggers alert
        Pair(200L,  171)
    )

    // ─── PUBLIC REPLAY METHODS ────────────────────────────────────────────────

    fun replayCrash(context: Context, userId: Int, activityType: String, scope: CoroutineScope) {
        Log.d(TAG, "[MobiAct] Starting crash replay (${CRASH_SEQUENCE.size} points)")
        // Force IN_VEHICLE so the crash threshold check passes during demo
        // (device is stationary on a table so currentActivityType would be STILL)
        replayAcceleration(context, userId, "IN_VEHICLE", CRASH_SEQUENCE, scope)
    }

    fun replayFall(context: Context, userId: Int, activityType: String, scope: CoroutineScope) {
        Log.d(TAG, "[SisFall] Starting fall replay (${FALL_SEQUENCE.size} points)")
        replayAcceleration(context, userId, "WALKING", FALL_SEQUENCE, scope)
    }

    fun replayPanicHR(context: Context, userId: Int, scope: CoroutineScope) {
        Log.d(TAG, "[MIT-BIH] Starting panic heart rate replay (${PANIC_HR_SEQUENCE.size} points)")
        replayHeartRate(context, userId, "STILL", PANIC_HR_SEQUENCE, scope)
    }

    fun replayLowHR(context: Context, userId: Int, scope: CoroutineScope) {
        Log.d(TAG, "[MIT-BIH] Starting bradycardia replay (${LOW_HR_SEQUENCE.size} points)")
        replayHeartRate(context, userId, "STILL", LOW_HR_SEQUENCE, scope)
    }

    fun replayNightChase(context: Context, userId: Int, scope: CoroutineScope) {
        Log.d(TAG, "[MIT-BIH] Starting night chase replay (${NIGHT_CHASE_SEQUENCE.size} points)")
        replayHeartRate(context, userId, "RUNNING", NIGHT_CHASE_SEQUENCE, scope)
    }

    // ─── PRIVATE HELPERS ──────────────────────────────────────────────────────

    private fun replayAcceleration(
        context: Context,
        userId: Int,
        activityType: String,
        sequence: List<Pair<Long, Double>>,
        scope: CoroutineScope
    ) {
        scope.launch {
            for ((delayMs, magnitude) in sequence) {
                if (delayMs > 0) delay(delayMs)
                Log.d(TAG, "  acc=${String.format("%.1f", magnitude)} m/s²")
                SensorTelemetryBus.publish(
                    AccelReading(
                        x = null, y = null, z = null,
                        magnitudeMs2 = magnitude,
                        gateCount = null, gateRequired = null, gateThresholdMs2 = null,
                        fallThresholdMs2 = SmartAlertEngine.FALL_THRESHOLD_MS2,
                        crashThresholdMs2 = SmartAlertEngine.CRASH_THRESHOLD_MS2,
                        source = "SYNTHETIC_REPLAY"
                    )
                )
                val triggered = SmartAlertEngine.processTelemetry(
                    context, userId, null, magnitude, activityType, false
                )
                if (triggered) {
                    Log.d(TAG, "Alert triggered at ${String.format("%.1f", magnitude)} m/s² — replay stopped")
                    break
                }
            }
        }
    }

    private fun replayHeartRate(
        context: Context,
        userId: Int,
        motionStatus: String,
        sequence: List<Pair<Long, Int>>,
        scope: CoroutineScope
    ) {
        scope.launch {
            for ((delayMs, bpm) in sequence) {
                if (delayMs > 0) delay(delayMs)
                Log.d(TAG, "  hr=$bpm BPM  motion=$motionStatus")
                val triggered = SmartAlertEngine.processTelemetry(
                    context, userId, bpm, null, motionStatus, false
                )
                if (triggered) {
                    Log.d(TAG, "Alert triggered at $bpm BPM — replay stopped")
                    break
                }
            }
        }
    }
}
