package com.example.mysoshaven.service

import android.content.Context
import android.util.Log
import com.example.mysoshaven.utils.AccelReading
import com.example.mysoshaven.utils.SensorTelemetryBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader

/**
 * Replays REAL dataset recordings (not synthetic points) through SmartAlertEngine,
 * for demoing the system against actual fall / ECG data rather than hand-authored
 * sequences.
 *
 * File resolution order (both fall and heart-rate):
 *   1. <externalFilesDir>/datasets/<name>   — pushed via `adb push`, no rebuild needed
 *   2. assets/datasets/<name>               — bundled sample checked into the app
 *
 * To swap in your own real recording for a demo without rebuilding the APK:
 *   adb push my_real_fall.csv \
 *     /sdcard/Android/data/com.example.mysoshaven/files/datasets/fall.csv
 *   adb push my_real_ecg.txt \
 *     /sdcard/Android/data/com.example.mysoshaven/files/datasets/hr.txt
 *
 * Expected formats:
 *
 *   Fall CSV (semicolon-separated, accelerometer logged in g):
 *     2020-07-16   14:58:22;1594936702.497339;portrait;0.139;-0.790;-0.761;
 *     <date>;<unix_epoch_seconds.fraction>;<orientation>;<x_g>;<y_g>;<z_g>;
 *
 *   Heart-rate annotation dump (MIT-BIH `rdann` output — beat times + labels):
 *         0:00.447      161     N    0    0    0
 *     <elapsed M:SS.mmm> <sample#> <beat type> ...
 *     Instantaneous BPM is derived from the R-R interval between consecutive
 *     beat annotations (rhythm/quality markers like "+", "~", "|" are skipped).
 */
object DatasetReplayer {
    private const val TAG = "DatasetReplayer"
    private const val G_TO_MS2 = 9.80665

    // MIT-BIH beat annotation codes — anything outside this set (+, ~, |, x, !, etc.)
    // is a rhythm/quality marker, not an actual heartbeat, and is skipped.
    private val BEAT_CODES = setOf(
        "N", "L", "R", "B", "A", "a", "J", "S", "V", "r", "F", "e", "j", "n", "E", "/", "f", "Q"
    )

    // ─── PUBLIC REPLAY METHODS ────────────────────────────────────────────────

    /**
     * Replays a real fall accelerometer recording. [motionStatus] is applied to every
     * row (the raw CSV has no activity label) — use "IN_VEHICLE" to test the crash
     * branch against the same file if desired.
     */
    fun replayFallDataset(
        context: Context,
        userId: Int,
        scope: CoroutineScope,
        assetFileName: String = "fall.csv",
        bundledFallback: String = "fall_sample.csv",
        motionStatus: String = "WALKING",
        speedFactor: Double = 1.0
    ) {
        val lines = readLines(context, assetFileName, bundledFallback) ?: return
        val points = parseFallCsv(lines)
        if (points.isEmpty()) {
            Log.w(TAG, "Fall dataset had no parsable rows")
            return
        }
        Log.d(TAG, "Replaying real fall dataset (${points.size} rows, source=${resolvedSource})")

        scope.launch {
            var prevTimestamp: Double? = null
            for (row in points) {
                val delayMs = prevTimestamp?.let { ((row.timestamp - it) * 1000 / speedFactor).toLong().coerceAtLeast(0) } ?: 0L
                prevTimestamp = row.timestamp
                if (delayMs > 0) delay(delayMs)

                val magnitudeMs2 = row.magnitudeG * G_TO_MS2
                Log.d(TAG, "  acc=${"%.2f".format(magnitudeMs2)} m/s² (${"%.3f".format(row.magnitudeG)} g)")

                SensorTelemetryBus.publish(
                    AccelReading(
                        x = row.x * G_TO_MS2, y = row.y * G_TO_MS2, z = row.z * G_TO_MS2,
                        magnitudeMs2 = magnitudeMs2,
                        gateCount = null, gateRequired = null, gateThresholdMs2 = null,
                        fallThresholdMs2 = SmartAlertEngine.FALL_THRESHOLD_MS2,
                        crashThresholdMs2 = SmartAlertEngine.CRASH_THRESHOLD_MS2,
                        source = "FALL_DATASET"
                    )
                )

                val triggered = SmartAlertEngine.processTelemetry(
                    context, userId, null, magnitudeMs2, motionStatus, false
                )
                if (triggered) {
                    Log.d(TAG, "Alert triggered at ${"%.2f".format(magnitudeMs2)} m/s² — dataset replay stopped")
                    break
                }
            }
        }
    }

    /** Replays a real ECG beat-annotation recording, deriving instantaneous BPM from R-R intervals. */
    fun replayHeartRateDataset(
        context: Context,
        userId: Int,
        scope: CoroutineScope,
        assetFileName: String = "hr.txt",
        bundledFallback: String = "hr_sample.txt",
        motionStatus: String = "STILL",
        speedFactor: Double = 1.0
    ) {
        val lines = readLines(context, assetFileName, bundledFallback) ?: return
        val beats = parseHrAnnotations(lines)
        if (beats.size < 2) {
            Log.w(TAG, "Heart-rate dataset had fewer than 2 beat annotations — can't derive BPM")
            return
        }
        Log.d(TAG, "Replaying real HR dataset (${beats.size} beats, source=${resolvedSource})")

        scope.launch {
            for (i in 1 until beats.size) {
                val rrSeconds = beats[i] - beats[i - 1]
                if (rrSeconds <= 0) continue
                val delayMs = (rrSeconds * 1000 / speedFactor).toLong().coerceAtLeast(0)
                delay(delayMs)

                val bpm = (60.0 / rrSeconds).toInt()
                Log.d(TAG, "  hr=$bpm BPM (R-R=${"%.3f".format(rrSeconds)}s)  motion=$motionStatus")
                val triggered = SmartAlertEngine.processTelemetry(
                    context, userId, bpm, null, motionStatus, false
                )
                if (triggered) {
                    Log.d(TAG, "Alert triggered at $bpm BPM — dataset replay stopped")
                    break
                }
            }
        }
    }

    // ─── PARSING ──────────────────────────────────────────────────────────────

    private data class FallRow(
        val timestamp: Double,   // unix epoch seconds
        val x: Double, val y: Double, val z: Double,   // in g
        val magnitudeG: Double
    )

    private fun parseFallCsv(lines: List<String>): List<FallRow> {
        val points = mutableListOf<FallRow>()
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val fields = trimmed.split(";")
            if (fields.size < 6) continue
            try {
                val timestamp = fields[1].trim().toDouble()
                val x = fields[3].trim().toDouble()
                val y = fields[4].trim().toDouble()
                val z = fields[5].trim().toDouble()
                val magnitude = Math.sqrt(x * x + y * y + z * z)
                points.add(FallRow(timestamp, x, y, z, magnitude))
            } catch (e: NumberFormatException) {
                Log.w(TAG, "Skipping unparsable fall row: $trimmed")
            }
        }
        return points
    }

    /** Returns elapsed seconds for each actual beat annotation (rhythm/quality markers skipped). */
    private fun parseHrAnnotations(lines: List<String>): List<Double> {
        val beats = mutableListOf<Double>()
        for (line in lines) {
            val tokens = line.trim().split(Regex("\\s+"))
            if (tokens.size < 3) continue
            val type = tokens[2]
            if (type !in BEAT_CODES) continue
            val elapsed = parseElapsedSeconds(tokens[0]) ?: continue
            beats.add(elapsed)
        }
        return beats
    }

    /** Parses "M:SS.mmm" or "H:MM:SS.mmm" into total elapsed seconds. */
    private fun parseElapsedSeconds(time: String): Double? {
        return try {
            time.trim().split(":").fold(0.0) { acc, part -> acc * 60 + part.toDouble() }
        } catch (e: NumberFormatException) {
            null
        }
    }

    // ─── FILE RESOLUTION ──────────────────────────────────────────────────────

    private var resolvedSource: String = ""

    private fun readLines(context: Context, externalFileName: String, assetFileName: String): List<String>? {
        val externalDir = context.getExternalFilesDir("datasets")
        val externalFile = externalDir?.let { File(it, externalFileName) }
        if (externalFile != null && externalFile.exists()) {
            resolvedSource = "external:${externalFile.absolutePath}"
            return try {
                externalFile.readLines()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to read external dataset file: ${externalFile.absolutePath}", e)
                null
            }
        }
        return try {
            resolvedSource = "asset:datasets/$assetFileName"
            BufferedReader(InputStreamReader(context.assets.open("datasets/$assetFileName"))).readLines()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read bundled dataset asset: datasets/$assetFileName", e)
            null
        }
    }
}
