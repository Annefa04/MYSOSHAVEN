package com.example.mysoshaven.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.mysoshaven.R
import com.example.mysoshaven.ui.home.HomeActivity
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MyFirebaseMessagingService : FirebaseMessagingService() {

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        super.onMessageReceived(remoteMessage)
        
        Log.d(TAG, "From: ${remoteMessage.from}")

        // Check if message contains a data payload.
        if (remoteMessage.data.isNotEmpty()) {
            Log.d(TAG, "Message data payload: ${remoteMessage.data}")
            if (remoteMessage.data["type"] == "SOS_ALERT") {
                // Metric B — T4: alert received on this device
                val receiverId = com.example.mysoshaven.utils.SessionManager(this).getUserId()
                if (receiverId != -1) {
                    com.example.mysoshaven.utils.MetricsLogger.logAlertReceived(receiverId)
                }
                sendEmergencyNotification(
                    remoteMessage.notification?.title ?: "EMERGENCY ALERT",
                    remoteMessage.notification?.body ?: "A contact needs help!"
                )
            }
        }

        // Check if message contains a notification payload.
        remoteMessage.notification?.let {
            Log.d(TAG, "Message Notification Body: ${it.body}")
            // If it's a standard notification, you can handle it here if data is empty
        }
    }

    private fun sendEmergencyNotification(title: String, messageBody: String) {
        val intent = Intent(this, HomeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_IMMUTABLE
        )

        val channelId = "emergency_push_channel"
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val audioAttributes = AudioAttributes.Builder()
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .setUsage(AudioAttributes.USAGE_ALARM)
                .build()

            val channel = NotificationChannel(
                channelId,
                "Emergency Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Critical SOS notifications"
                setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), audioAttributes)
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 500, 200, 500, 200, 500)
            }
            notificationManager.createNotificationChannel(channel)
        }

        val notificationBuilder = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_sos_alert)
            .setContentTitle(title)
            .setContentText(messageBody)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setFullScreenIntent(pendingIntent, true) // Show on lock screen
            .setContentIntent(pendingIntent)

        val notification = notificationBuilder.build()
        // FLAG_INSISTENT makes the audio/vibration repeat until dismissed
        notification.flags = notification.flags or android.app.Notification.FLAG_INSISTENT
        
        notificationManager.notify(SOS_NOTIFICATION_ID, notification)
        
        // Start recurring vibration every 60 seconds as per system flow
        startRecurringVibration()
    }

    private fun startRecurringVibration() {
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val runnable = object : Runnable {
            override fun run() {
                triggerEmergencyVibration()
                handler.postDelayed(this, 60000) // Repeat every 60 seconds
            }
        }
        handler.post(runnable)
    }

    private fun triggerEmergencyVibration() {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vibratorManager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vibratorManager.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }

        val pattern = longArrayOf(0, 1000, 500, 1000, 500, 1000)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(pattern, -1)
        }
    }

    override fun onNewToken(token: String) {
        Log.d(TAG, "Refreshed token: $token")
        val userId = com.example.mysoshaven.utils.SessionManager(this).getUserId()
        if (userId == -1) return
        CoroutineScope(Dispatchers.IO).
        launch {
            try {
                com.example.mysoshaven.repository.AuthRepository().updateFcmToken(userId, token)
                Log.d(TAG, "FCM token updated for user $userId")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to save refreshed FCM token", e)
            }
        }
    }

    companion object {
        private const val TAG = "MyFirebaseMsgService"
        private const val SOS_NOTIFICATION_ID = 911
    }
}
