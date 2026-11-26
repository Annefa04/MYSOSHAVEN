package com.example.mysoshaven.receiver

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.example.mysoshaven.service.LiveLocationService
import com.example.mysoshaven.utils.SessionManager

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == "android.intent.action.QUICKBOOT_POWERON") {
            
            // Check if user is logged in
            val sessionManager = SessionManager(context)
            val userId = sessionManager.getUserId()
            
            // Check if we have the required permissions before starting
            val hasFineLocation = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED

            if (userId != -1 && hasFineLocation) {
                val serviceIntent = Intent(context, LiveLocationService::class.java)
                ContextCompat.startForegroundService(context, serviceIntent)
            }
        }
    }
}
