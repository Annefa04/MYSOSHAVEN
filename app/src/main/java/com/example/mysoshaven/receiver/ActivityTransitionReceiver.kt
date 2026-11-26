package com.example.mysoshaven.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import com.example.mysoshaven.service.LiveLocationService
import com.google.android.gms.location.ActivityTransitionResult
import com.google.android.gms.location.DetectedActivity

class ActivityTransitionReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "ActivityTransitionReceiver"
    }

    override fun onReceive(context: Context, intent: Intent) {
        Log.d(TAG, "Activity transition broadcast received")

        if (ActivityTransitionResult.hasResult(intent)) {
            val result = ActivityTransitionResult.extractResult(intent) ?: return
            for (event in result.transitionEvents) {
                val activityType = when (event.activityType) {
                    DetectedActivity.IN_VEHICLE -> "IN_VEHICLE"
                    DetectedActivity.ON_BICYCLE -> "ON_BICYCLE"
                    DetectedActivity.RUNNING -> "RUNNING"
                    DetectedActivity.STILL -> "STILL"
                    DetectedActivity.WALKING -> "WALKING"
                    else -> "UNKNOWN (${event.activityType})"
                }

                val transitionType = when (event.transitionType) {
                    0 -> "ENTER" // ActivityTransition.ACTIVITY_TRANSITION_ENTER
                    1 -> "EXIT"  // ActivityTransition.ACTIVITY_TRANSITION_EXIT
                    else -> "UNKNOWN (${event.transitionType})"
                }

                val logMessage = "Activity transition: $activityType - $transitionType"
                Log.d(TAG, logMessage)

                // Show a short toast to visually confirm it works on screen
                Toast.makeText(context, logMessage, Toast.LENGTH_SHORT).show()

                // Forward to LiveLocationService to display in foreground notification
                val serviceIntent = Intent(context, LiveLocationService::class.java).apply {
                    action = "UPDATE_ACTIVITY"
                    putExtra("ACTIVITY_TYPE", activityType)
                    putExtra("TRANSITION_TYPE", transitionType)
                }
                context.startService(serviceIntent)
            }
        }
    }
}
