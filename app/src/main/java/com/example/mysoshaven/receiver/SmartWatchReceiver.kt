package com.example.mysoshaven.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.mysoshaven.service.SmartWatchDataManager
import com.example.mysoshaven.utils.SessionManager

/**
 * Receives biometric data broadcasts from any source:
 *   - Wear OS companion module
 *   - Samsung Health SDK
 *   - BLE heart rate app
 *   - ADB (for demo/testing)
 *
 * Expected intent extras:
 *   heart_rate     (Int)     — BPM from watch heart rate sensor
 *   acceleration   (Double)  — m/s² from watch accelerometer
 *   motion_status  (String)  — STILL / WALKING / RUNNING / IN_VEHICLE
 *   fall_detected  (Boolean) — true if watch detected a fall
 */
class SmartWatchReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION = "com.example.mysoshaven.BIOMETRIC_UPDATE"
        private const val TAG = "SmartWatchReceiver"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return

        val userId = SessionManager(context).getUserId()
        if (userId == -1) {
            Log.w(TAG, "No logged-in user — ignoring biometric broadcast")
            return
        }

        val heartRate     = intent.getIntExtra("heart_rate", -1).takeIf { it > 0 }
        val acceleration  = if (intent.hasExtra("acceleration"))
                                intent.getDoubleExtra("acceleration", 0.0).takeIf { it >= 0 }
                            else null
        val motionStatus  = intent.getStringExtra("motion_status")
        val fallDetected  = intent.getBooleanExtra("fall_detected", false)

        Log.d(TAG, "Broadcast received — HR=$heartRate, ACC=$acceleration, MOTION=$motionStatus, FALL=$fallDetected")

        SmartWatchDataManager.ingest(context, userId, heartRate, acceleration, motionStatus, fallDetected)
    }
}
