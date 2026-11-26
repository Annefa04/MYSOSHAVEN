package com.example.mysoshaven.ui.home

import android.content.Context
import android.os.Bundle
import android.widget.FrameLayout
import android.widget.Switch
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.mysoshaven.R

class NotificationSettingsActivity : AppCompatActivity() {

    private val prefName = "safety_prefs"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_notification_settings)

        val prefs = getSharedPreferences(prefName, Context.MODE_PRIVATE)

        val switchPush = findViewById<Switch>(R.id.switchPushNotif)
        val switchWhatsApp = findViewById<Switch>(R.id.switchWhatsApp)
        val switchSound = findViewById<Switch>(R.id.switchSound)

        switchPush.isChecked = prefs.getBoolean("notify_push", true)
        switchWhatsApp.isChecked = prefs.getBoolean("notify_whatsapp", true)
        switchSound.isChecked = prefs.getBoolean("notify_sound", true)

        switchPush.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("notify_push", isChecked).apply()
            Toast.makeText(
                this,
                if (isChecked) "Push notifications enabled" else "Push notifications disabled — SOS alerts from group members will be silenced",
                Toast.LENGTH_SHORT
            ).show()
        }

        switchWhatsApp.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("notify_whatsapp", isChecked).apply()
            Toast.makeText(
                this,
                if (isChecked) "WhatsApp alerts enabled" else "WhatsApp alerts disabled — no messages sent when you trigger SOS",
                Toast.LENGTH_SHORT
            ).show()
        }

        switchSound.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("notify_sound", isChecked).apply()
            Toast.makeText(
                this,
                if (isChecked) "Sound & vibration enabled" else "Sound & vibration disabled",
                Toast.LENGTH_SHORT
            ).show()
        }

        findViewById<android.view.View>(R.id.btnBack).setOnClickListener { finish() }

        findViewById<FrameLayout>(R.id.btnSaveNotifications).setOnClickListener {
            Toast.makeText(this, "Notification settings saved", Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
