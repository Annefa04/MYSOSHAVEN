package com.example.mysoshaven.utils

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * One live snapshot of accelerometer telemetry, published by whichever source is
 * currently feeding SmartAlertEngine (live sensor, a real dataset replay, or a
 * synthetic replay) so a debug UI can show exactly what the detection engine sees.
 *
 * [x]/[y]/[z] are null when the source has no per-axis data (synthetic replays only
 * carry a magnitude). [gateCount]/[gateRequired]/[gateThresholdMs2] are null when the
 * source bypasses LiveLocationService's pre-screening gate (dataset/synthetic replay
 * call SmartAlertEngine directly, same as the existing REPLAY_* actions).
 */
data class AccelReading(
    val x: Double?,
    val y: Double?,
    val z: Double?,
    val magnitudeMs2: Double,
    val gateCount: Int?,
    val gateRequired: Int?,
    val gateThresholdMs2: Double?,
    val fallThresholdMs2: Double,
    val crashThresholdMs2: Double,
    val source: String,
    val timestampMs: Long = System.currentTimeMillis()
)

object SensorTelemetryBus {
    private val _latest = MutableStateFlow<AccelReading?>(null)
    val latest = _latest.asStateFlow()

    fun publish(reading: AccelReading) {
        _latest.value = reading
    }
}
