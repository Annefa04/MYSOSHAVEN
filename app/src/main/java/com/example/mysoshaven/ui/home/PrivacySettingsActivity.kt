package com.example.mysoshaven.ui.home

import android.content.Context
import android.os.Bundle
import android.widget.FrameLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.mysoshaven.R

class PrivacySettingsActivity : AppCompatActivity() {

    private val prefName = "privacy_prefs"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_privacy_settings)

        val prefs = getSharedPreferences(prefName, Context.MODE_PRIVATE)

        val switchShareLocation    = findViewById<Switch>(R.id.switchShareLocation)
        val switchVisibleInCircles = findViewById<Switch>(R.id.switchVisibleInCircles)
        val switchSosAlert         = findViewById<Switch>(R.id.switchSosAlert)
        val switchAnalytics        = findViewById<Switch>(R.id.switchAnalytics)
        val switchSmartWatch       = findViewById<Switch>(R.id.switchSmartWatch)
        val tvSmartWatchStatus     = findViewById<android.widget.TextView>(R.id.tvSmartWatchStatus)

        // Load saved values
        switchShareLocation.isChecked    = prefs.getBoolean("share_location", true)
        switchVisibleInCircles.isChecked = prefs.getBoolean("visible_in_circles", true)
        switchSosAlert.isChecked         = prefs.getBoolean("sos_alert", true)
        switchAnalytics.isChecked        = prefs.getBoolean("analytics", false)
        switchSmartWatch.isChecked       = prefs.getBoolean("smartwatch_connected", false)
        tvSmartWatchStatus.text = if (switchSmartWatch.isChecked)
            "On — reading heart rate from Health Connect"
        else
            "Off — heart rate monitoring disabled"

        // Save immediately and give feedback on every toggle
        switchShareLocation.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("share_location", isChecked).apply()
            Toast.makeText(
                this,
                if (isChecked) "Location sharing enabled" else "Location sharing disabled — contacts won't see your location",
                Toast.LENGTH_SHORT
            ).show()
        }

        switchVisibleInCircles.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("visible_in_circles", isChecked).apply()
            Toast.makeText(
                this,
                if (isChecked) "Visible in safety circles" else "Hidden from safety circles — check-in alerts won't be sent",
                Toast.LENGTH_SHORT
            ).show()
        }

        switchSosAlert.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("sos_alert", isChecked).apply()
            Toast.makeText(
                this,
                if (isChecked) "Emergency contact will be notified on SOS" else "Emergency contact won't be notified on SOS",
                Toast.LENGTH_SHORT
            ).show()
        }

        switchAnalytics.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("analytics", isChecked).apply()
            Toast.makeText(
                this,
                if (isChecked) "Anonymous analytics enabled" else "Anonymous analytics disabled",
                Toast.LENGTH_SHORT
            ).show()
        }

        switchSmartWatch.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("smartwatch_connected", isChecked).apply()
            tvSmartWatchStatus.text = if (isChecked)
                "On — reading heart rate from Health Connect"
            else
                "Off — heart rate monitoring disabled"
            Toast.makeText(
                this,
                if (isChecked) "Smartwatch connected — heart rate monitoring enabled"
                else "Smartwatch disconnected — heart rate monitoring disabled",
                Toast.LENGTH_SHORT
            ).show()
        }

        findViewById<android.view.View>(R.id.btnBack).setOnClickListener { finish() }

        // Save button still works as a "done" action
        findViewById<FrameLayout>(R.id.btnSavePrivacy).setOnClickListener {
            Toast.makeText(this, "Privacy settings saved", Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
