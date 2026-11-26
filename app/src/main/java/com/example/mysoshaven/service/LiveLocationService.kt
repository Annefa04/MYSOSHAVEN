package com.example.mysoshaven.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.os.BatteryManager
import android.os.Build
import android.os.HandlerThread
import android.os.IBinder
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import com.example.mysoshaven.R
import com.example.mysoshaven.receiver.ActivityTransitionReceiver
import com.example.mysoshaven.repository.CheckInRepository
import com.example.mysoshaven.repository.LiveLocationRepository
import com.example.mysoshaven.utils.SessionManager
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.location.ActivityRecognition
import com.google.android.gms.location.ActivityTransition
import com.google.android.gms.location.ActivityTransitionRequest
import com.google.android.gms.location.DetectedActivity
import io.github.jan.supabase.realtime.broadcastFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

class LiveLocationService : Service() {

    // ─── Core dependencies ────────────────────────────────────────────────────
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private lateinit var repository: LiveLocationRepository
    private val checkInRepository = CheckInRepository()

    // ─── State ────────────────────────────────────────────────────────────────
    private var userId: Int = -1
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val alertedSos = mutableMapOf<Int, Long>()
    private var pendingSosJob: kotlinx.coroutines.Job? = null
    private var currentActivityType: String = "STILL"
    private var currentTransitionType: String = "ENTER"

    private var currentVibrator: android.os.Vibrator? = null

    // ─── Check-in state ───────────────────────────────────────────────────────
    // IDs of saved places the user is currently inside (enter/exit tracking)
    private val insidePlaces = java.util.concurrent.ConcurrentHashMap<Int, Boolean>()
    private var cachedSavedPlaces: List<com.example.mysoshaven.data.model.SavedPlace> = emptyList()
    private val cachedMemberNames = mutableMapOf<Int, String>()
    private var lastPlacesLoadTime: Long = 0L
    private val PLACES_CACHE_TTL_MS = 5 * 60_000L
    private var cachedUserName: String = ""
    // Startup grace period — silently populate insidePlaces for 2 min without notifying
    private var serviceStartTime: Long = 0L
    private val CHECKIN_GRACE_MS = 2 * 60_000L

    // Tracking state
    private var lastTrackedLocation: android.location.Location? = null
    private var lastTrackedTime: Long = 0L
    private var lastMovementTime: Long = 0L
    @Volatile private var demoFreeze = false

    private val locationThread = HandlerThread("MySOS_LocationThread").also { it.start() }

    // Accelerometer
    private lateinit var sensorManager: SensorManager
    private var accelerometerSensor: Sensor? = null
    private var lastSensorAlertTime: Long = 0L
    private val SENSOR_COOLDOWN_MS = 10_000L

    // Resource locks
    private var wakeLock: android.os.PowerManager.WakeLock? = null
    private var wifiLock: android.net.wifi.WifiManager.WifiLock? = null
    // Reused per-upload lock — created once in onCreate, re-acquired each use
    private var uploadLock: android.os.PowerManager.WakeLock? = null

    // ─── Constants ────────────────────────────────────────────────────────────
    companion object {
        private const val TAG = "LiveLocationService"

        private const val FOREGROUND_CHANNEL_ID   = "live_location_channel"
        private const val FOREGROUND_NOTIFICATION_ID = 12345

        private const val SOS_CHANNEL_ID = "sos_urgent_channel_v12"
        private const val SOS_CHANNEL_OLD_ID = "sos_urgent_channel_v10"

        // Set directly by SmartAlertEngine — volatile so all threads see it instantly
        @Volatile var isLocationFrozen: Boolean = false
        // Read by HomepageFragment to display current activity status
        @Volatile var currentActivity: String = "STILL"

        private const val NORMAL_INTERVAL_MS = 5_000L
        private const val SOS_INTERVAL_MS    = 2_000L

        private const val SOS_COOLDOWN_MS = 300_000L

    private const val CHECK_IN_CHANNEL_ID = "check_in_channel"
    }

    // ─── Service lifecycle ────────────────────────────────────────────────────

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()

        val sessionManager = SessionManager(this)
        userId = sessionManager.getUserId()
        serviceStartTime = System.currentTimeMillis()
        Log.d(TAG, "Service created for userId=$userId")

        val powerManager = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        wakeLock = powerManager.newWakeLock(
            android.os.PowerManager.PARTIAL_WAKE_LOCK,
            "MySOSHaven::RealtimeWakeLock"
        ).also { it.acquire() } // no timeout — released in onDestroy

        uploadLock = powerManager.newWakeLock(
            android.os.PowerManager.PARTIAL_WAKE_LOCK, "MySOSHaven::UploadLock"
        )

        val wifiManager = getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
        wifiLock = wifiManager.createWifiLock(
            android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF,
            "MySOSHaven::WifiLock"
        ).also { it.acquire() }

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        repository = LiveLocationRepository(applicationContext)

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accelerometerSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        accelerometerSensor?.let {
            sensorManager.registerListener(accelerometerListener, it, SensorManager.SENSOR_DELAY_GAME)
            Log.d(TAG, "Accelerometer sensor registered")
        } ?: Log.w(TAG, "No linear acceleration sensor available on this device")

        createForegroundChannel()
        createSosChannel()
        // Become a foreground service immediately in onCreate so Android never has
        // a window where the service is running without a foreground notification.
        // onStartCommand also calls startForeground, but if the system kills and
        // restarts the service (START_STICKY) there can be a brief gap.
        startForeground(FOREGROUND_NOTIFICATION_ID, createForegroundNotification())
        startRealtimeSosMonitoring()
        registerActivityTransitions()
    }

    // Consecutive high-G readings required before forwarding to SmartAlertEngine.
    // A single brief spike (stumble, phone drop) increments the counter but does NOT
    // trigger an alert by itself. Two readings above the gate within 2 s do.
    private var highGCount     = 0
    private var firstHighGTime = 0L
    private val HIGH_G_WINDOW_MS   = 5_000L   // both readings must be within 5 s
    private val HIGH_G_GATE_MS2    = 14.0
    private val HIGH_G_CONSECUTIVE = SmartAlertEngine.REQUIRED_CONSECUTIVE_READINGS

    private val accelerometerListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (demoFreeze || isLocationFrozen) return
            if (userId == -1) return

            val now = System.currentTimeMillis()
            if (now - lastSensorAlertTime < SENSOR_COOLDOWN_MS) return

            val x = event.values[0].toDouble()
            val y = event.values[1].toDouble()
            val z = event.values[2].toDouble()
            val magnitude = Math.sqrt(x * x + y * y + z * z)

            if (magnitude >= HIGH_G_GATE_MS2) {
                // Start or extend the confirmation window
                if (highGCount == 0) firstHighGTime = now
                val windowOpen = (now - firstHighGTime) <= HIGH_G_WINDOW_MS
                if (windowOpen) {
                    highGCount++
                    Log.d(TAG, "High-G reading $highGCount/${HIGH_G_CONSECUTIVE}: ${String.format("%.1f", magnitude)} m/s²")
                    if (highGCount >= HIGH_G_CONSECUTIVE) {
                        // Confirmed sustained impact — forward to alert engine
                        highGCount = 0
                        lastSensorAlertTime = now
                        SmartAlertEngine.processTelemetry(
                            this@LiveLocationService,
                            userId,
                            null,
                            magnitude,
                            currentActivityType,
                            false
                        )
                    }
                } else {
                    // Previous window expired — start fresh
                    highGCount     = 1
                    firstHighGTime = now
                }
            } else {
                // Below gate — reset counter so a brief spike + pause doesn't accumulate
                highGCount = 0
            }

            com.example.mysoshaven.utils.SensorTelemetryBus.publish(
                com.example.mysoshaven.utils.AccelReading(
                    x = x, y = y, z = z,
                    magnitudeMs2 = magnitude,
                    gateCount = highGCount,
                    gateRequired = HIGH_G_CONSECUTIVE,
                    gateThresholdMs2 = HIGH_G_GATE_MS2,
                    fallThresholdMs2 = SmartAlertEngine.FALL_THRESHOLD_MS2,
                    crashThresholdMs2 = SmartAlertEngine.CRASH_THRESHOLD_MS2,
                    source = "LIVE_SENSOR"
                )
            )
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {

        when (intent?.action) {

            "STOP_ALARM" -> {
                Log.d(TAG, "STOP_ALARM received — cancelling pending SOS")
                pendingSosJob?.cancel()
                pendingSosJob = null
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancelAll()
                currentVibrator?.cancel()
                currentVibrator = null
                demoFreeze = false
                isLocationFrozen = false
                requestLocationUpdates(NORMAL_INTERVAL_MS)
                nm.notify(FOREGROUND_NOTIFICATION_ID, createForegroundNotification())
                // Force an immediate location push so the timestamp resets to "just now"
                if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED && userId != -1
                ) {
                    fusedLocationClient.lastLocation.addOnSuccessListener { location ->
                        if (location != null) {
                            serviceScope.launch {
                                repository.updateLocation(
                                    userId, location.latitude, location.longitude,
                                    getBatteryLevel(), activityType = currentActivityType
                                )
                            }
                        }
                    }
                }
                return START_STICKY
            }

            "FREEZE_LOCATION_FOR_DEMO" -> {
                Log.d(TAG, "Freezing location updates for demo")
                demoFreeze = true
                isLocationFrozen = true
                if (::locationCallback.isInitialized) {
                    fusedLocationClient.removeLocationUpdates(locationCallback)
                }
                // Stamp the exact crash location to Supabase immediately
                if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED && userId != -1
                ) {
                    fusedLocationClient.lastLocation.addOnSuccessListener { location ->
                        if (location != null) {
                            serviceScope.launch {
                                repository.updateLocation(
                                    userId, location.latitude, location.longitude,
                                    getBatteryLevel(), activityType = currentActivityType
                                )
                                Log.d(TAG, "Crash location stamped: ${location.latitude}, ${location.longitude}")
                            }
                        }
                    }
                }
                return START_STICKY
            }

            "SIMULATE_CRASH" -> {
                Log.d(TAG, "Simulating crash via ADB")
                SmartAlertEngine.processTelemetry(this, userId, null, 20.0, "IN_VEHICLE", false)
                return START_STICKY
            }

            "REPLAY_CRASH" -> {
                Log.d(TAG, "Replaying MobiAct crash sensor sequence")
                SensorDataReplayer.replayCrash(this, userId, currentActivityType, serviceScope)
                return START_STICKY
            }

            "REPLAY_FALL" -> {
                Log.d(TAG, "Replaying SisFall fall sensor sequence")
                SensorDataReplayer.replayFall(this, userId, currentActivityType, serviceScope)
                return START_STICKY
            }

            "REPLAY_PANIC_HR" -> {
                Log.d(TAG, "Replaying MIT-BIH panic heart rate sequence")
                SensorDataReplayer.replayPanicHR(this, userId, serviceScope)
                return START_STICKY
            }

            "REPLAY_LOW_HR" -> {
                Log.d(TAG, "Replaying MIT-BIH bradycardia sequence")
                SensorDataReplayer.replayLowHR(this, userId, serviceScope)
                return START_STICKY
            }

            "REPLAY_NIGHT_CHASE" -> {
                Log.d(TAG, "Replaying MIT-BIH night chase sequence")
                SensorDataReplayer.replayNightChase(this, userId, serviceScope)
                return START_STICKY
            }

            "REPLAY_FALL_DATASET" -> {
                Log.d(TAG, "Replaying real fall dataset")
                val speed = intent.getDoubleExtra("SPEED_FACTOR", 1.0)
                DatasetReplayer.replayFallDataset(this, userId, serviceScope, speedFactor = speed)
                return START_STICKY
            }

            "REPLAY_HR_DATASET" -> {
                Log.d(TAG, "Replaying real heart-rate dataset")
                val speed = intent.getDoubleExtra("SPEED_FACTOR", 1.0)
                DatasetReplayer.replayHeartRateDataset(this, userId, serviceScope, speedFactor = speed)
                return START_STICKY
            }

            // One-shot manual injection for testing without a dataset file.
            // X/Y/Z are in m/s² — the same units SmartAlertEngine compares against
            // (fall ≥ 25.0, crash ≥ 39.2). MOTION_STATUS defaults to WALKING; pass
            // IN_VEHICLE to exercise the crash branch.
            //
            //   adb shell am startservice -n com.example.mysoshaven/.service.LiveLocationService \
            //     -a INJECT_ACCEL --ef X 0.0 --ef Y 0.0 --ef Z 26.0
            "INJECT_ACCEL" -> {
                val x = intent.getFloatExtra("X", 0f).toDouble()
                val y = intent.getFloatExtra("Y", 0f).toDouble()
                val z = intent.getFloatExtra("Z", 0f).toDouble()
                val motion = intent.getStringExtra("MOTION_STATUS") ?: "WALKING"
                val magnitude = Math.sqrt(x * x + y * y + z * z)
                Log.d(TAG, "INJECT_ACCEL x=$x y=$y z=$z |a|=${"%.2f".format(magnitude)} motion=$motion")

                com.example.mysoshaven.utils.SensorTelemetryBus.publish(
                    com.example.mysoshaven.utils.AccelReading(
                        x = x, y = y, z = z,
                        magnitudeMs2 = magnitude,
                        gateCount = null, gateRequired = null, gateThresholdMs2 = null,
                        fallThresholdMs2 = SmartAlertEngine.FALL_THRESHOLD_MS2,
                        crashThresholdMs2 = SmartAlertEngine.CRASH_THRESHOLD_MS2,
                        source = "ADB_INJECT"
                    )
                )
                SmartAlertEngine.processTelemetry(this, userId, null, magnitude, motion, false)
                return START_STICKY
            }

            // One-shot manual heart-rate injection. MOTION_STATUS defaults to STILL;
            // pass RUNNING/WALKING/ON_BICYCLE to exercise the workout-aware branch
            // (only the 180 BPM panic threshold applies during exercise).
            //
            //   adb shell am startservice -n com.example.mysoshaven/.service.LiveLocationService \
            //     -a INJECT_HR --ei BPM 190
            "INJECT_HR" -> {
                val bpm = intent.getIntExtra("BPM", 0)
                val motion = intent.getStringExtra("MOTION_STATUS") ?: "STILL"
                Log.d(TAG, "INJECT_HR bpm=$bpm motion=$motion")
                SmartAlertEngine.processTelemetry(this, userId, bpm, null, motion, false)
                return START_STICKY
            }

            "SIMULATE_HIGH_HR" -> {
                Log.d(TAG, "Simulating HIGH heart rate (190 BPM)")
                SmartAlertEngine.processTelemetry(this, userId, 190, null, "STILL", false)
                return START_STICKY
            }

            "SIMULATE_LOW_HR" -> {
                Log.d(TAG, "Simulating LOW heart rate (30 BPM)")
                SmartAlertEngine.processTelemetry(this, userId, 30, null, "STILL", false)
                return START_STICKY
            }

            "SIMULATE_FALL" -> {
                Log.d(TAG, "Simulating fall detection")
                SmartAlertEngine.processTelemetry(this, userId, null, 30.0, "WALKING", true)
                return START_STICKY
            }

            "SIMULATE_PANIC" -> {
                Log.d(TAG, "Simulating panic/chase (190 BPM while running)")
                SmartAlertEngine.processTelemetry(this, userId, 190, null, "RUNNING", false)
                return START_STICKY
            }

            "SIMULATE_NIGHT" -> {
                Log.d(TAG, "Simulating abnormal night activity")
                SmartAlertEngine.processTelemetry(this, userId, 185, null, "RUNNING", false)
                return START_STICKY
            }

            "SIMULATE_CHECKIN" -> {
                val placeName = intent.getStringExtra("PLACE_NAME") ?: "Test Place"
                Log.d(TAG, "Simulating check-in at '$placeName'")
                serviceScope.launch {
                    if (cachedUserName.isEmpty()) cachedUserName = repository.getUserName(userId)
                    val groups = repository.getUserGroups(userId).getOrNull() ?: emptyList()
                    notifyCheckIn(placeName, 0.0, 0.0, groups)
                }
                return START_STICKY
            }

            "UPDATE_ACTIVITY" -> {
                currentActivityType = intent.getStringExtra("ACTIVITY_TYPE") ?: "STILL"
                currentTransitionType = intent.getStringExtra("TRANSITION_TYPE") ?: "ENTER"
                currentActivity = currentActivityType
                Log.d(TAG, "Activity updated: $currentActivityType $currentTransitionType")
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                // Push activity change to Supabase immediately so the map badge updates now
                if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED && userId != -1
                ) {
                    fusedLocationClient.lastLocation.addOnSuccessListener { location ->
                        if (location != null) {
                            serviceScope.launch {
                                repository.updateLocation(
                                    userId, location.latitude, location.longitude,
                                    getBatteryLevel(), activityType = currentActivityType
                                )
                                val myGroups = repository.getUserGroups(userId).getOrNull() ?: emptyList()
                                nm.notify(FOREGROUND_NOTIFICATION_ID, createForegroundNotification(myGroups.size))
                            }
                        }
                    }
                }
                return START_STICKY
            }

            "START_SOS_COUNTDOWN" -> {
                val sosUserId   = intent.getIntExtra("USER_ID", userId)
                val sosReason   = intent.getStringExtra("REASON")        ?: "Emergency detected"
                val scenario    = intent.getStringExtra("SCENARIO_TYPE") ?: "MANUAL"
                val t1Ms        = intent.getLongExtra("DETECTION_T1_MS", System.currentTimeMillis())
                pendingSosJob?.cancel()
                pendingSosJob = serviceScope.launch {
                    Log.w(TAG, "Auto-SOS countdown: 15 s window started")
                    delay(15_000L)
                    Log.w(TAG, "Auto-SOS countdown expired — dispatching SOS now")
                    try {
                        repository.triggerSos(sosUserId, null, null, "Automatic", t1Ms,
                            senderName = cachedUserName.ifEmpty { SessionManager(this@LiveLocationService).getUserName() ?: "A group member" })
                        Log.w(TAG, "Auto-SOS dispatched for userId=$sosUserId reason=$sosReason")
                    } catch (e: Exception) {
                        Log.e(TAG, "Auto-SOS dispatch failed", e)
                    }
                }
                return START_STICKY
            }

            else -> {
                if (intent?.getBooleanExtra("FORCE_ALARM", false) == true) {
                    val senderName = intent.getStringExtra("SENDER_NAME") ?: "Group Member"
                    Log.d(TAG, "PUSH ALARM triggered for: $senderName")
                    triggerLocalSosNotification(senderName)
                }
            }
        }

        val notification = createForegroundNotification()
        startForeground(FOREGROUND_NOTIFICATION_ID, notification)
        requestLocationUpdates(NORMAL_INTERVAL_MS)
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        Log.d(TAG, "App swiped away — scheduling service restart")
        val restartIntent = Intent(applicationContext, this.javaClass).apply {
            setPackage(packageName)
        }
        val pending = android.app.PendingIntent.getService(
            applicationContext, 1, restartIntent,
            android.app.PendingIntent.FLAG_ONE_SHOT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        val am = getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager
        val triggerAt = android.os.SystemClock.elapsedRealtime() + 1_000L
        // setExactAndAllowWhileIdle fires even in doze mode, preventing the 9-minute
        // deferral that setAndAllowWhileIdle can incur on battery-optimised devices.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                // Exact alarms not permitted — use inexact as fallback
                am.setAndAllowWhileIdle(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
            } else {
                am.setExactAndAllowWhileIdle(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
            }
        } else {
            am.set(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
        }
    }

    // ─── Reverse geocoding ────────────────────────────────────────────────────

    private suspend fun getAddressName(lat: Double, lng: Double): String {
        if (lat == 0.0 && lng == 0.0) return "Unknown Location"
        return withContext(Dispatchers.IO) {
            try {
                val geocoder = android.location.Geocoder(this@LiveLocationService, java.util.Locale.getDefault())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    var result = "Unknown Location"
                    val latch = java.util.concurrent.CountDownLatch(1)
                    geocoder.getFromLocation(lat, lng, 1) { addresses ->
                        result = formatAddress(addresses.firstOrNull())
                        latch.countDown()
                    }
                    latch.await(3, java.util.concurrent.TimeUnit.SECONDS)
                    result
                } else {
                    @Suppress("DEPRECATION")
                    val addresses = geocoder.getFromLocation(lat, lng, 1)
                    formatAddress(addresses?.firstOrNull())
                }
            } catch (e: Exception) {
                Log.e(TAG, "Geocoding failed for ($lat, $lng)", e)
                "Unknown Location"
            }
        }
    }

    private fun formatAddress(address: android.location.Address?): String {
        if (address == null) return "Unknown Location"
        val parts = mutableListOf<String>()
        address.thoroughfare?.let { parts.add(it) }
        (address.subLocality ?: address.locality)?.let { parts.add(it) }
        return parts.joinToString(", ").ifEmpty {
            address.getAddressLine(0)?.split(",")?.firstOrNull()?.trim() ?: "Unknown Location"
        }
    }

    // ─── Check-in geofence ────────────────────────────────────────────────────

    private suspend fun checkNearbyPlaces(location: android.location.Location) {
        if (userId == -1) return
        val now = System.currentTimeMillis()

        // Resolve groups once — used for both cache refresh and broadcast
        val groups = if (LiveLocationRepository.cachedGroups.isNotEmpty()) {
            LiveLocationRepository.cachedGroups
        } else {
            repository.getUserGroups(userId).getOrNull() ?: emptyList()
        }

        // Reload saved places for all group members periodically
        if (cachedSavedPlaces.isEmpty() || now - lastPlacesLoadTime > PLACES_CACHE_TTL_MS) {
            val memberIds = mutableSetOf(userId)
            for (group in groups) {
                val gId = group.groupId ?: continue
                val members = repository.getGroupMembers(gId).getOrNull() ?: continue
                for (member in members) {
                    val mId = member.userId ?: continue
                    memberIds.add(mId)
                    cachedMemberNames[mId] = member.fullName
                }
            }
            cachedSavedPlaces = checkInRepository.getGroupMembersSavedPlaces(memberIds.toList()).getOrNull() ?: emptyList()
            lastPlacesLoadTime = now
        }
        if (cachedSavedPlaces.isEmpty()) return

        if (cachedUserName.isEmpty()) {
            cachedUserName = repository.getUserName(userId)
        }

        val inGracePeriod = now - serviceStartTime < CHECKIN_GRACE_MS

        for (place in cachedSavedPlaces) {
            val placeId = place.id ?: continue
            val placeLocation = android.location.Location("").apply {
                latitude = place.latitude
                longitude = place.longitude
            }
            val distance = location.distanceTo(placeLocation)
            val radius = place.radiusMeters.toFloat()

            if (distance <= radius) {
                if (!insidePlaces.containsKey(placeId)) {
                    insidePlaces[placeId] = true
                    if (!inGracePeriod) {
                        // "Home" for own place, "Ali's Home" for a group member's place
                        val displayName = if (place.userId == userId) {
                            place.name
                        } else {
                            val ownerFirst = (cachedMemberNames[place.userId] ?: "Member")
                                .split(" ").firstOrNull() ?: "Member"
                            "$ownerFirst's ${place.name}"
                        }
                        Log.d(TAG, "User entered '$displayName' (${distance.toInt()}m away)")
                        if (com.example.mysoshaven.utils.PrivacyManager.isVisibleInCircles(this@LiveLocationService)) {
                            notifyCheckIn(displayName, location.latitude, location.longitude, groups)
                        }
                    }
                }
            } else if (distance > radius + 100f) {
                // 100m hysteresis to avoid flip-flopping on the boundary
                insidePlaces.remove(placeId)
            }
        }
    }

    private suspend fun notifyCheckIn(
        placeName: String,
        lat: Double,
        lng: Double,
        groups: List<com.example.mysoshaven.data.model.Group>
    ) {
        showCheckInNotification(placeName)
        checkInRepository.broadcastCheckIn(userId, cachedUserName, placeName, lat, lng, groups)
    }

    private fun showCheckInNotification(placeName: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            nm.getNotificationChannel(CHECK_IN_CHANNEL_ID) == null) {
            android.app.NotificationChannel(
                CHECK_IN_CHANNEL_ID,
                "Check-in Alerts",
                android.app.NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifies when you arrive at saved places"
                nm.createNotificationChannel(this)
            }
        }
        val notification = NotificationCompat.Builder(this, CHECK_IN_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("You've arrived at $placeName")
            .setContentText("Your group members have been notified.")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()
        nm.notify((System.currentTimeMillis() % 100_000).toInt(), notification)
    }

    private fun showGroupCheckInNotification(userName: String, placeName: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            nm.getNotificationChannel(CHECK_IN_CHANNEL_ID) == null) {
            android.app.NotificationChannel(
                CHECK_IN_CHANNEL_ID,
                "Check-in Alerts",
                android.app.NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifies when group members arrive at saved places"
                nm.createNotificationChannel(this)
            }
        }
        val intent = Intent(this, com.example.mysoshaven.ui.home.HomeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val pendingIntent = android.app.PendingIntent.getActivity(
            this, System.currentTimeMillis().toInt(), intent,
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(this, CHECK_IN_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("$userName has arrived 📍")
            .setContentText("$userName just arrived at $placeName")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        nm.notify((System.currentTimeMillis() % 100_000).toInt(), notification)
    }

    override fun onDestroy() {
        super.onDestroy()
        fusedLocationClient.removeLocationUpdates(locationCallback)
        unregisterActivityTransitions()
        sensorManager.unregisterListener(accelerometerListener)
        locationThread.quitSafely()
        wakeLock?.let  { if (it.isHeld) it.release() }
        wifiLock?.let  { if (it.isHeld) it.release() }
        uploadLock?.let { if (it.isHeld) it.release() }
        currentVibrator?.cancel()
        Log.d(TAG, "Service destroyed and resources released")
    }

    // ─── Notification channels ────────────────────────────────────────────────

    private fun createForegroundChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                FOREGROUND_CHANNEL_ID,
                "Live Location Tracking",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps MySOS Haven running in the background"
            }
            (getSystemService(NotificationManager::class.java)).createNotificationChannel(channel)
        }
    }

    private fun createSosChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.deleteNotificationChannel(SOS_CHANNEL_OLD_ID)
            nm.deleteNotificationChannel("sos_urgent_channel_v11")

            val audioAttributes = AudioAttributes.Builder()
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .setUsage(AudioAttributes.USAGE_ALARM)
                .build()

            val channel = NotificationChannel(
                SOS_CHANNEL_ID,
                "URGENT SOS Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Critical emergency alerts — always audible"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 1000, 300, 1000, 300, 1000)
                setSound(
                    android.provider.Settings.System.DEFAULT_ALARM_ALERT_URI,
                    audioAttributes
                )
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(channel)
        }
    }

    // ─── Foreground notification ──────────────────────────────────────────────

    private fun createForegroundNotification(groupCount: Int = 0): Notification {
        val baseText = if (groupCount > 0)
            "Monitoring SOS in $groupCount group${if (groupCount > 1) "s" else ""}"
        else
            "Live location tracking is active"

        val text = "$baseText | Status: $currentActivityType ($currentTransitionType)"

        return NotificationCompat.Builder(this, FOREGROUND_CHANNEL_ID)
            .setContentTitle("MySOS Haven")
            .setContentText(text)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .build()
    }

    // ─── SOS alert notification + vibration ───────────────────────────────────

    private fun triggerLocalSosNotification(
        userName: String,
        lat: Double = 0.0,
        lng: Double = 0.0
    ) {
        val pushEnabled = com.example.mysoshaven.utils.PrivacyManager.isPushNotificationEnabled(this)
        val soundEnabled = com.example.mysoshaven.utils.PrivacyManager.isSoundVibrationEnabled(this)

        if (!pushEnabled && !soundEnabled) {
            Log.d(TAG, "Push and sound both disabled — suppressing SOS notification for $userName")
            return
        }

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (soundEnabled) {
            currentVibrator?.cancel()
            currentVibrator = (getSystemService(Context.VIBRATOR_SERVICE) as android.os.Vibrator).also {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    it.vibrate(
                        android.os.VibrationEffect.createWaveform(
                            longArrayOf(0, 1000, 300, 1000, 300, 1000),
                            1
                        )
                    )
                } else {
                    @Suppress("DEPRECATION")
                    it.vibrate(longArrayOf(0, 1000, 300, 1000, 300, 1000), 1)
                }
            }
        }

        if (!pushEnabled) {
            Log.d(TAG, "Push disabled — vibrated only for $userName")
            return
        }

        val intent = Intent(this, com.example.mysoshaven.ui.home.HomeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            putExtra("FROM_SOS", true)
            putExtra("SOS_LAT", lat)
            putExtra("SOS_LNG", lng)
        }
        val pendingIntent = android.app.PendingIntent.getActivity(
            this,
            System.currentTimeMillis().toInt(),
            intent,
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = Intent(this, LiveLocationService::class.java).apply {
            action = "STOP_ALARM"
        }
        val stopPending = android.app.PendingIntent.getService(
            this, 0, stopIntent,
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(this, SOS_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("🚨 EMERGENCY: $userName")
            .setContentText("$userName triggered an SOS! Tap to view location.")
            .setStyle(NotificationCompat.BigTextStyle()
                .bigText("$userName needs help right now! Tap to open the map and see their live location."))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setFullScreenIntent(pendingIntent, true)
            .setContentIntent(pendingIntent)
            .addAction(R.mipmap.ic_launcher, "Stop Alarm", stopPending)
            .setAutoCancel(false)
            .setOngoing(true)
            .build()

        val notifId = (System.currentTimeMillis() % 1_000_000).toInt()
        nm.notify(notifId, notification)
        Log.d(TAG, "SOS notification fired for $userName")
    }

    // ─── Location updates ─────────────────────────────────────────────────────

    private fun requestLocationUpdates(intervalMs: Long = NORMAL_INTERVAL_MS) {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED &&
            ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "Location permission not granted — skipping updates")
            return
        }

        locationCallback = object : LocationCallback() {
            override fun onLocationResult(locationResult: LocationResult) {
                if (demoFreeze || isLocationFrozen) return

                val location = locationResult.lastLocation ?: return
                val battery = getBatteryLevel()
                val currentTime = System.currentTimeMillis()

                // Metric B — log GPS accuracy on every fix (only if analytics is enabled)
                if (userId != -1 && location.hasAccuracy() &&
                    com.example.mysoshaven.utils.PrivacyManager.isAnalyticsEnabled(this@LiveLocationService)) {
                    com.example.mysoshaven.utils.MetricsLogger.logGpsSample(userId, location.accuracy)
                }

                if (lastTrackedLocation == null) lastMovementTime = currentTime
                else if (lastTrackedLocation!!.distanceTo(location) > 2.0) lastMovementTime = currentTime

                lastTrackedLocation = location
                lastTrackedTime = currentTime

                if (userId != -1) {
                    if (com.example.mysoshaven.utils.PrivacyManager.isShareLocationEnabled(this@LiveLocationService)) {
                        uploadLock?.acquire(10_000L)
                        serviceScope.launch {
                            try {
                                repository.updateLocation(userId, location.latitude, location.longitude, battery, activityType = currentActivityType)
                            } finally {
                                uploadLock?.let { if (it.isHeld) it.release() }
                            }
                        }
                    }
                    serviceScope.launch { checkNearbyPlaces(location) }
                }
            }
        }

        val locationRequest = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, intervalMs)
            .setMinUpdateIntervalMillis(intervalMs / 2)
            .build()

        fusedLocationClient.requestLocationUpdates(
            locationRequest,
            locationCallback,
            locationThread.looper
        )
        Log.d(TAG, "Location updates requested at ${intervalMs}ms interval")
    }

    fun setSOSMode(active: Boolean) {
        fusedLocationClient.removeLocationUpdates(locationCallback)
        requestLocationUpdates(if (active) SOS_INTERVAL_MS else NORMAL_INTERVAL_MS)
    }

    // ─── Battery ──────────────────────────────────────────────────────────────

    private fun getBatteryLevel(): Int {
        // Primary method: sticky broadcast — same source Android uses for the status bar icon.
        // Works correctly on real devices AND emulators (respects Extended Controls battery value).
        val intent = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (intent != null) {
            val level = intent.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1)
            if (level >= 0 && scale > 0) {
                return (level * 100 / scale.toFloat()).toInt().coerceIn(0, 100)
            }
        }
        // Fallback: BatteryManager API (Android 5+).
        // BATTERY_PROPERTY_CAPACITY can return Integer.MIN_VALUE when unsupported — clamp it.
        val bm = getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
        val raw = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return if (raw in 0..100) raw else 50
    }

    // ─── Realtime SOS monitoring ──────────────────────────────────────────────

    private fun startRealtimeSosMonitoring() {
        val activeListeners  = mutableSetOf<Int>()
        var hasBackupListener = false

        serviceScope.launch {
            while (true) {
                try {
                    val sessionManager = SessionManager(this@LiveLocationService)
                    userId = sessionManager.getUserId()

                    if (userId == -1) {
                        delay(5000)
                        continue
                    }

                    repository.connectRealtime()
                    val myGroups = repository.getUserGroups(userId).getOrNull() ?: emptyList()
                    // Warm the SOS group cache so triggerSos needs zero DB calls at press time
                    com.example.mysoshaven.repository.LiveLocationRepository.cachedGroups     = myGroups
                    com.example.mysoshaven.repository.LiveLocationRepository.cachedGroupsTime = System.currentTimeMillis()
                    // Populate member name cache so SOS notifications show the real sender name
                    for (g in myGroups) {
                        val gId = g.groupId ?: continue
                        repository.getGroupMembers(gId).getOrNull()?.forEach { m ->
                            m.userId?.let { uid -> cachedMemberNames[uid] = m.fullName }
                        }
                    }

                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(FOREGROUND_NOTIFICATION_ID, createForegroundNotification(myGroups.size))

                    for (group in myGroups) {
                        val gId = group.groupId ?: continue
                        if (activeListeners.contains(gId)) continue
                        activeListeners.add(gId)

                        launch {
                            try {
                                val broadcastChannel = repository.getBroadcastChannel(gId)
                                val sosFlow = broadcastChannel.broadcastFlow<JsonObject>("sos_alert")
                                val checkInFlow = broadcastChannel.broadcastFlow<JsonObject>("check_in_alert")
                                broadcastChannel.subscribe()

                                launch {
                                    sosFlow.collect { json ->
                                        val senderId = json["user_id"]?.jsonPrimitive?.intOrNull ?: -1
                                        val lat = json["latitude"]?.jsonPrimitive?.doubleOrNull ?: 0.0
                                        val lng = json["longitude"]?.jsonPrimitive?.doubleOrNull ?: 0.0
                                        val senderName = json["sender_name"]?.jsonPrimitive?.contentOrNull
                                            ?: cachedMemberNames[senderId]
                                            ?: "A group member"

                                        if (senderId != userId) {
                                            com.example.mysoshaven.utils.MetricsLogger.logAlertReceived(userId)
                                            triggerLocalSosNotification(senderName, lat, lng)
                                        }
                                    }
                                }

                                launch {
                                    checkInFlow.collect { json ->
                                        val senderId = json["user_id"]?.jsonPrimitive?.intOrNull ?: -1
                                        if (senderId != userId) {
                                            val userName = json["user_name"]?.jsonPrimitive?.contentOrNull ?: "A member"
                                            val placeName = json["place_name"]?.jsonPrimitive?.contentOrNull ?: "a location"
                                            showGroupCheckInNotification(userName, placeName)
                                        }
                                    }
                                }
                            } catch (e: Exception) {
                                Log.e(TAG, "Broadcast listener error for group $gId", e)
                                activeListeners.remove(gId)
                            }
                        }
                    }

                    if (!hasBackupListener) {
                        hasBackupListener = true
                        launch {
                            try {
                                val flow = repository.subscribeToSosAlerts()
                                repository.subscribeChannel()
                                flow.collect { alert ->
                                    if (alert.status == "Active" && alert.userId != userId) {
                                        val senderName = cachedMemberNames[alert.userId] ?: "A group member"
                                        triggerLocalSosNotification(
                                            senderName,
                                            alert.latitude ?: 0.0,
                                            alert.longitude ?: 0.0
                                        )
                                    }
                                }
                            } catch (e: Exception) {
                                Log.e(TAG, "Database SOS listener error", e)
                                hasBackupListener = false
                            }
                        }
                    }

                    delay(60_000)
                    checkSosAlerts()

                } catch (e: Exception) {
                    Log.e(TAG, "SOS monitoring connection error", e)
                    delay(5000)
                }
            }
        }
    }

    // ─── Polling backup (tertiary safety net) ─────────────────────────────────

    private suspend fun checkSosAlerts() {
        if (userId == -1) return
        try {
            val groups = repository.getUserGroups(userId).getOrNull() ?: return
            val memberIds = mutableSetOf<Int>()
            val userMap   = mutableMapOf<Int, com.example.mysoshaven.data.model.User>()

            for (group in groups) {
                val gId = group.groupId ?: continue
                val members = repository.getGroupMembers(gId).getOrNull() ?: continue
                for (u in members) {
                    val uid = u.userId ?: continue
                    memberIds.add(uid)
                    userMap[uid] = u
                }
            }

            memberIds.remove(userId)
            if (memberIds.isEmpty()) return

            val alerts = repository.getActiveSosAlerts(memberIds.toList()).getOrNull() ?: return

            for (alert in alerts) {
                val isRecent = alert.alertTime?.let {
                    try {
                        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.getDefault())
                            .also { f -> f.timeZone = java.util.TimeZone.getTimeZone("UTC") }
                        val date = fmt.parse(it)
                        date != null && System.currentTimeMillis() - date.time < SOS_COOLDOWN_MS
                    } catch (e: Exception) { false }
                } ?: false

                if (!isRecent) continue

                val lastAlerted = alertedSos[alert.userId] ?: 0L
                val now = System.currentTimeMillis()
                if (now - lastAlerted > SOS_COOLDOWN_MS) {
                    alertedSos[alert.userId] = now
                    val userName = userMap[alert.userId]?.fullName ?: "A group member"
                    triggerLocalSosNotification(userName, alert.latitude ?: 0.0, alert.longitude ?: 0.0)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "checkSosAlerts error", e)
        }
    }

    private fun registerActivityTransitions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACTIVITY_RECOGNITION)
                != PackageManager.PERMISSION_GRANTED
            ) {
                Log.w(TAG, "Activity recognition permission not granted")
                return
            }
        }

        val transitions = mutableListOf<ActivityTransition>()
        val activities = listOf(
            DetectedActivity.IN_VEHICLE,
            DetectedActivity.ON_BICYCLE,
            DetectedActivity.RUNNING,
            DetectedActivity.STILL,
            DetectedActivity.WALKING
        )

        for (activity in activities) {
            transitions.add(
                ActivityTransition.Builder()
                    .setActivityType(activity)
                    .setActivityTransition(ActivityTransition.ACTIVITY_TRANSITION_ENTER)
                    .build()
            )
            transitions.add(
                ActivityTransition.Builder()
                    .setActivityType(activity)
                    .setActivityTransition(ActivityTransition.ACTIVITY_TRANSITION_EXIT)
                    .build()
            )
        }

        val request = ActivityTransitionRequest(transitions)
        val intent = Intent(this, ActivityTransitionReceiver::class.java)
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            android.app.PendingIntent.FLAG_MUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            android.app.PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pendingIntent = android.app.PendingIntent.getBroadcast(this, 0, intent, flags)

        ActivityRecognition.getClient(this)
            .requestActivityTransitionUpdates(request, pendingIntent)
            .addOnSuccessListener { Log.d(TAG, "Activity transitions registered") }
            .addOnFailureListener { e -> Log.e(TAG, "Failed to register activity transitions", e) }
    }

    private fun unregisterActivityTransitions() {
        val intent = Intent(this, ActivityTransitionReceiver::class.java)
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            android.app.PendingIntent.FLAG_MUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            android.app.PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pendingIntent = android.app.PendingIntent.getBroadcast(this, 0, intent, flags)
        try {
            ActivityRecognition.getClient(this)
                .removeActivityTransitionUpdates(pendingIntent)
                .addOnSuccessListener { Log.d(TAG, "Activity transitions unregistered") }
                .addOnFailureListener { e -> Log.e(TAG, "Failed to unregister activity transitions", e) }
        } catch (e: Exception) {
            Log.e(TAG, "Error unregistering activity transitions", e)
        }
    }
}
