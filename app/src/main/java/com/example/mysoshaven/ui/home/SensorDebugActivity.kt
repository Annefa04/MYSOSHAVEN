package com.example.mysoshaven.ui.home

import android.content.res.ColorStateList
import android.os.Bundle
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.mysoshaven.R
import com.example.mysoshaven.utils.AccelReading
import com.example.mysoshaven.utils.SensorTelemetryBus
import kotlinx.coroutines.launch

/**
 * Live readout of whatever telemetry is currently feeding SmartAlertEngine —
 * for demoing fall/crash detection against real x/y/z data in front of an
 * evaluator, rather than just narrating what the countdown screen implies.
 */
class SensorDebugActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_sensor_debug)

        findViewById<android.view.View>(R.id.btnBack).setOnClickListener { finish() }

        val tvSource      = findViewById<TextView>(R.id.tvSource)
        val tvStatus      = findViewById<TextView>(R.id.tvStatus)
        val tvGate        = findViewById<TextView>(R.id.tvGate)
        val bannerStatus  = findViewById<android.view.View>(R.id.bannerStatus)
        val tvX           = findViewById<TextView>(R.id.tvX)
        val tvY           = findViewById<TextView>(R.id.tvY)
        val tvZ           = findViewById<TextView>(R.id.tvZ)
        val tvMagnitude   = findViewById<TextView>(R.id.tvMagnitude)
        val progressMag   = findViewById<ProgressBar>(R.id.progressMagnitude)
        val tvThresholds  = findViewById<TextView>(R.id.tvThresholds)

        lifecycleScope.launch {
            SensorTelemetryBus.latest.collect { reading ->
                if (reading == null) return@collect
                render(reading, tvSource, tvStatus, tvGate, bannerStatus, tvX, tvY, tvZ, tvMagnitude, progressMag, tvThresholds)
            }
        }
    }

    private fun render(
        r: AccelReading,
        tvSource: TextView, tvStatus: TextView, tvGate: TextView, bannerStatus: android.view.View,
        tvX: TextView, tvY: TextView, tvZ: TextView,
        tvMagnitude: TextView, progressMag: ProgressBar, tvThresholds: TextView
    ) {
        tvSource.text = "Source: ${r.source}"
        tvX.text = r.x?.let { "%.2f".format(it) } ?: "—"
        tvY.text = r.y?.let { "%.2f".format(it) } ?: "—"
        tvZ.text = r.z?.let { "%.2f".format(it) } ?: "—"
        tvMagnitude.text = "%.2f m/s²".format(r.magnitudeMs2)
        tvThresholds.text = "Fall ≥ %.1f m/s²   •   Crash ≥ %.1f m/s² (IN_VEHICLE)".format(r.fallThresholdMs2, r.crashThresholdMs2)

        val maxScale = (r.crashThresholdMs2 * 1.2 * 10).toInt().coerceAtLeast(1)
        progressMag.max = maxScale
        progressMag.progress = (r.magnitudeMs2 * 10).toInt().coerceIn(0, maxScale)

        val (statusText, colorRes) = when {
            r.magnitudeMs2 >= r.crashThresholdMs2 -> "CRASH THRESHOLD EXCEEDED" to R.color.red_sos
            r.magnitudeMs2 >= r.fallThresholdMs2   -> "FALL THRESHOLD EXCEEDED" to R.color.red_sos
            r.gateRequired != null && r.gateCount != null && r.gateCount > 0 -> "GATE BUILDING" to R.color.orange_moving
            else -> "NORMAL" to R.color.green_safe
        }
        tvStatus.text = statusText
        bannerStatus.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, colorRes))

        tvGate.text = if (r.gateThresholdMs2 != null && r.gateCount != null && r.gateRequired != null)
            "Pre-screen gate: ${r.gateCount}/${r.gateRequired} readings ≥ %.1f m/s²".format(r.gateThresholdMs2)
        else
            "No pre-screening gate for this source (direct replay)"
    }
}
