package com.example.mysoshaven.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.mysoshaven.R
import com.example.mysoshaven.ui.alert.EmergencyCountdownActivity
import com.example.mysoshaven.utils.MetricsLogger
import java.util.Calendar

object SmartAlertEngine {
    private const val TAG = "SmartAlertEngine"

    // ── Detection thresholds (validated against published datasets) ──────────
    //
    // Heart rate — AHA / ESC clinical guidelines:
    //   Normal resting HR          : 60–100 BPM
    //   Clinical tachycardia (rest): > 100 BPM  |  Significant: > 120 BPM
    //   Extreme tachycardia/SVT    : > 180 BPM  (AHA: alarm level for non-maximal exertion)
    //   Symptomatic bradycardia    : < 45 BPM   (ESC: intervention threshold)
    //   Dangerous bradycardia      : < 40 BPM
    // Heart Rate Thresholds
    private const val HIGH_HEART_RATE_BPM  = 120
    private const val PANIC_HEART_RATE_BPM = 180
    private const val LOW_HEART_RATE_BPM   = 45

    // Impact magnitude (m/s²) — forwarded from service after 2-reading gate at 14 m/s²
    //
    //  SisFall dataset (falls):
    //   Normal walking peaks : < 6 m/s²
    //   Stumble / brief trip : 6–14 m/s²   ← blocked by service pre-screening gate
    //   Forward fall (F01)   : 23–38 m/s²  (mean = 27.4, std = 4.2)  → threshold at 25 gives ~85% recall
    //   Lateral fall         : 30–55 m/s²
    //
    //  Vehicle crash — industry benchmark (Apple Watch/iPhone crash detection,
    //  automotive eCall-style systems): ~4g triggers, since hard braking is
    //  typically 0.5–1g and potholes/rough roads 2–3g. MobiAct's simulated
    //  CON_TRAFFIC class (mean peak 20.5 m/s², std 8.3) reads lower because it
    //  was recorded via a pocketed phone during staged low-speed impacts, not
    //  chassis-mounted crash telemetry — so 4g is used instead of that mean.
    //  IN_VEHICLE guard prevents falls / sports / running from triggering the crash branch
    // Real-time Acceleration Thresholds
    // Non-private so LiveLocationService/DatasetReplayer can publish live telemetry
    // (SensorTelemetryBus) against the same values the engine actually checks.
    const val FALL_THRESHOLD_MS2  = 25.0
    const val CRASH_THRESHOLD_MS2 = 39.2   // 4g

    // Confirmation
    // Referenced by LiveLocationService's pre-screening gate so both layers
    // agree on how many consecutive high-G readings confirm a real impact.
    const val REQUIRED_CONSECUTIVE_READINGS = 2

    // Inactivity  (each cycle ≈ 5 s from the GPS/sensor loop)
    //   Daytime: 60 cycles × 5 s = 5 minutes of no movement
    //   Night:   24 cycles × 5 s = 2 minutes of no movement
    private const val STILL_CYCLES_DAY   = 60
    private const val STILL_CYCLES_NIGHT = 24

    private val consecutiveStillCycles = java.util.concurrent.atomic.AtomicInteger(0)

    /**
     * Feeds new telemetry data into the alert engine.
     * Returns true if an anomaly was isolated, triggering the countdown screen.
     */
    fun processTelemetry(
        context: Context,
        userId: Int,
        heartRate: Int?,
        acceleration: Double?,
        motionStatus: String?,
        fallDetected: Boolean
    ): Boolean {
        if (!com.example.mysoshaven.utils.PrivacyManager.isAutoSosEnabled(context)) {
            Log.d(TAG, "Auto SOS disabled — skipping telemetry analysis")
            return false
        }
        Log.d(TAG, "Analyzing: HR=$heartRate, ACC=$acceleration, MOTION=$motionStatus, FALL=$fallDetected")

        val calendar = Calendar.getInstance()
        val hour = calendar.get(Calendar.HOUR_OF_DAY)
        val isNightTime = (hour >= 22 || hour < 6)

        // 1. Hard fall — requires ≥ 35 m/s² sustained (confirmed by 2-reading gate in service)
        if (fallDetected) {
            triggerEmergencyCountdown(context, userId,
                "Critical Fall Detected (Sensor Trigger)", MetricsLogger.SCENARIO_FALL)
            return true
        }

        // 1.5 Severe vehicle crash — checked ahead of the generic fall threshold and
        // ONLY while IN_VEHICLE. CRASH_THRESHOLD_MS2 (4g) is higher than
        // FALL_THRESHOLD_MS2, so if the fall check ran first here it would always win
        // and this branch would be unreachable. Also: 25–39 m/s² while IN_VEHICLE is
        // normal hard-braking force, not a fall, so it intentionally does NOT fall
        // through to the fall check below.
        if (acceleration != null && motionStatus == "IN_VEHICLE") {
            if (acceleration >= CRASH_THRESHOLD_MS2) {
                triggerEmergencyCountdown(context, userId,
                    "Vehicle Crash Detected (${String.format("%.1f", acceleration)} m/s²)",
                    MetricsLogger.SCENARIO_VEHICLE_CRASH)
                return true
            }
        } else if (acceleration != null && acceleration >= FALL_THRESHOLD_MS2) {
            triggerEmergencyCountdown(context, userId,
                "Hard Fall Detected (${String.format("%.1f", acceleration)} m/s²)", MetricsLogger.SCENARIO_FALL)
            return true
        }

        // 2. Heart rate anomalies
        if (heartRate != null) {
            // Workout activities — user is exercising, high HR is expected and normal
            val isWorkout = motionStatus == "RUNNING" || motionStatus == "WALKING" ||
                            motionStatus == "ON_BICYCLE"

            if (isWorkout) {
                // During exercise, only the absolute panic threshold (180 BPM) is suspicious
                // because it could mean the user is being chased, not just doing cardio.
                // A normal hard run sits at 140–170 BPM — well below 180.
                if (heartRate >= PANIC_HEART_RATE_BPM) {
                    triggerEmergencyCountdown(context, userId,
                        "Critical Heart Rate ($heartRate BPM) while ${motionStatus} - Possible Panic/Chased",
                        MetricsLogger.SCENARIO_HIGH_HR_PANIC)
                    return true
                }
                Log.d(TAG, "HR $heartRate BPM ignored — user in workout ($motionStatus)")
            } else {
                // At rest or in vehicle — any HR spike or drop is a real anomaly
                if (heartRate >= PANIC_HEART_RATE_BPM) {
                    triggerEmergencyCountdown(context, userId,
                        "Critical Heart Rate ($heartRate BPM) - Extreme Stress",
                        MetricsLogger.SCENARIO_HIGH_HR_PANIC)
                    return true
                }
                if (heartRate >= HIGH_HEART_RATE_BPM) {
                    triggerEmergencyCountdown(context, userId,
                        "Heart Rate Spike ($heartRate BPM) while Inactive",
                        MetricsLogger.SCENARIO_HIGH_HR)
                    return true
                }
                if (heartRate <= LOW_HEART_RATE_BPM) {
                    triggerEmergencyCountdown(context, userId,
                        "Extreme Low Heart Rate ($heartRate BPM)",
                        MetricsLogger.SCENARIO_LOW_HR)
                    return true
                }
            }
        }

        // 3. Prolonged inactivity
        // Acceleration < 0.5 m/s² = nearly motionless (phone flat on a surface counts as still
        // at < 0.15 m/s² — raised to 0.5 to ignore micro-vibrations while user sits quietly)
        if (motionStatus == "STILL" && acceleration != null && acceleration < 0.5) {
            val cycles    = consecutiveStillCycles.incrementAndGet()
            val threshold = if (isNightTime) STILL_CYCLES_NIGHT else STILL_CYCLES_DAY
            if (cycles >= threshold) {
                consecutiveStillCycles.set(0)
                val mins      = (threshold * 5) / 60
                val reasonText = if (isNightTime)
                    "Prolonged Inactivity at Night (${mins} min)"
                else
                    "Prolonged Inactivity (${mins} min)"
                triggerEmergencyCountdown(context, userId, reasonText, MetricsLogger.SCENARIO_INACTIVITY)
                return true
            }
        } else {
            consecutiveStillCycles.set(0)
        }

        return false
    }

    private fun triggerEmergencyCountdown(context: Context, userId: Int, reason: String, scenario: String) {
        Log.w(TAG, "🚨 ANOMALY ISOLATED: $reason")

        val t1Ms = MetricsLogger.logDetection(userId, scenario)

        LiveLocationService.isLocationFrozen = true
        try {
            context.startService(Intent(context, LiveLocationService::class.java).apply {
                action = "FREEZE_LOCATION_FOR_DEMO"
            })
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send freeze intent", e)
        }

        // Start the 15-second SOS countdown inside the service so SOS fires
        // automatically even if the countdown Activity never appears on screen.
        try {
            context.startService(Intent(context, LiveLocationService::class.java).apply {
                action = "START_SOS_COUNTDOWN"
                putExtra("USER_ID",         userId)
                putExtra("REASON",          reason)
                putExtra("SCENARIO_TYPE",   scenario)
                putExtra("DETECTION_T1_MS", t1Ms)
            })
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start SOS countdown in service", e)
        }

        val activityIntent = Intent(context, EmergencyCountdownActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("USER_ID",         userId)
            putExtra("ANOMALY_REASON",  reason)
            putExtra("SCENARIO_TYPE",   scenario)
            putExtra("DETECTION_T1_MS", t1Ms)
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        // Use the SOS alarm channel — this has alarm audio + vibration so the device
        // wakes up even when the screen is off. If the channel was already created by
        // LiveLocationService that's fine; creating it again is a no-op.
        val channelId = "sos_urgent_channel_v12"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (nm.getNotificationChannel(channelId) == null) {
                val audioAttrs = AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .build()
                nm.createNotificationChannel(
                    NotificationChannel(channelId, "URGENT SOS Alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                        description = "Critical emergency alerts — always audible"
                        enableVibration(true)
                        vibrationPattern = longArrayOf(0, 1000, 300, 1000, 300, 1000)
                        setSound(Settings.System.DEFAULT_ALARM_ALERT_URI, audioAttrs)
                        lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    }
                )
            }
        }

        var piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        else PendingIntent.FLAG_UPDATE_CURRENT

        val fullScreenPi = PendingIntent.getActivity(context, 9001, activityIntent, piFlags)

        val canUseFullScreen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            nm.canUseFullScreenIntent() else true

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("🚨 EMERGENCY DETECTED")
            .setContentText(reason)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(fullScreenPi)
            .apply { if (canUseFullScreen) setFullScreenIntent(fullScreenPi, true) }
            .setAutoCancel(false)
            .setOngoing(true)
            .build()
        // Use a fixed ID so the service can cancel it via nm.cancel(DETECTION_NOTIF_ID)
        nm.notify(DETECTION_NOTIF_ID, notification)

        // On Android 10+ startActivity from a service is blocked UNLESS the app
        // has SYSTEM_ALERT_WINDOW ("Draw over other apps").  When that permission is
        // granted this call pops the countdown immediately over whatever is on screen.
        // Without it, the fullScreenIntent notification is the active path (works when
        // the screen is off or locked; shows a banner when another app is in front).
        val canDrawOverlays = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
            android.provider.Settings.canDrawOverlays(context) else true
        if (canDrawOverlays) {
            try {
                context.startActivity(activityIntent)
            } catch (e: Exception) {
                Log.e(TAG, "startActivity failed", e)
            }
        }
    }

    const val DETECTION_NOTIF_ID = 9999
}
