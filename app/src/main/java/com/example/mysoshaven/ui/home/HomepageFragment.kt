package com.example.mysoshaven.ui.home

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.ViewModelProvider
import com.example.mysoshaven.R
import com.example.mysoshaven.repository.LiveLocationRepository
import com.example.mysoshaven.service.HealthConnectManager
import com.example.mysoshaven.service.LiveLocationService
import com.example.mysoshaven.service.SmartWatchDataManager
import com.github.mikephil.charting.charts.LineChart
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.data.Entry
import com.github.mikephil.charting.data.LineData
import com.github.mikephil.charting.data.LineDataSet
import com.github.mikephil.charting.formatter.ValueFormatter
import com.example.mysoshaven.utils.SessionManager
import com.example.mysoshaven.viewmodel.SafeZoneViewModel
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class HomepageFragment : Fragment() {

    private lateinit var repository: LiveLocationRepository
    private lateinit var safeZoneViewModel: SafeZoneViewModel
    private lateinit var sessionManager: SessionManager
    private lateinit var fusedLocationClient: FusedLocationProviderClient

    private var btnSos: android.widget.FrameLayout? = null

    private val activityHandler = Handler(Looper.getMainLooper())
    private val activityRunnable = object : Runnable {
        override fun run() {
            view?.let { updateActivityStatusUi(it) }
            activityHandler.postDelayed(this, 3_000)
        }
    }

    private val healthHandler = Handler(Looper.getMainLooper())
    private val healthRunnable = object : Runnable {
        override fun run() {
            view?.let { fetchHealthConnectNow(it) }
            healthHandler.postDelayed(this, 3_600_000)  // 1 hour
        }
    }

    private var isRefreshing = false
    private var heartRateHistory: List<Pair<Long, Int>> = emptyList()

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_homepage, container, false)

        repository          = LiveLocationRepository()
        safeZoneViewModel   = ViewModelProvider(requireActivity()).get(SafeZoneViewModel::class.java)
        sessionManager      = SessionManager(requireContext())
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(requireContext())

        btnSos = view.findViewById(R.id.btnSos)
        val btnSafe        = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnSafe)
        val txtInstruction = view.findViewById<TextView>(R.id.txtSosInstruction)

        btnSos?.setOnClickListener { triggerSosAlert(btnSafe, txtInstruction) }
        btnSafe.setOnClickListener  { deactivateSos(btnSafe, txtInstruction) }

        // Show cached name instantly, then refresh from DB in the background
        view.findViewById<TextView>(R.id.txtUserName).text = sessionManager.getUserName() ?: ""

        val userId = sessionManager.getUserId()
        if (userId != -1) {
            loadUserData(view, userId)
            loadTrustedContacts(view, userId)
        }

        // Observe the shared SafeZoneViewModel — count updates automatically whenever
        // SafeZoneFragment (or this fragment) triggers a fetch.
        val countView = view.findViewById<TextView>(R.id.txtSafeZonesCount)
        safeZoneViewModel.safeZones.observe(viewLifecycleOwner) { zones ->
            countView.text = zones.size.toString()
        }
        loadSafeZonesNearby(view)
        checkFullScreenIntentPermission()

        view.findViewById<TextView>(R.id.btnRefreshHealth).setOnClickListener {
            fetchHealthConnectNow(view)
        }

        setupHeartRateChart(view.findViewById(R.id.heartRateChart))

        return view
    }

    private fun checkFullScreenIntentPermission() {
        val ctx = requireContext()

        // Android 14+: full-screen intent requires explicit user approval
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
            if (!nm.canUseFullScreenIntent()) {
                android.app.AlertDialog.Builder(ctx)
                    .setTitle("Permission Needed")
                    .setMessage("To show the emergency countdown screen when your phone is locked or the app is closed, please allow \"Display pop-up screens while running in the background\" for MySOS Haven.")
                    .setPositiveButton("Open Settings") { _, _ ->
                        val intent = Intent(android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                            data = android.net.Uri.parse("package:${ctx.packageName}")
                        }
                        startActivity(intent)
                    }
                    .setNegativeButton("Later", null)
                    .show()
                return
            }
        }

        // All Android versions: "Draw over other apps" is needed to auto-pop the
        // countdown screen while another app is in the foreground (screen-on case).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            !android.provider.Settings.canDrawOverlays(ctx)) {
            android.app.AlertDialog.Builder(ctx)
                .setTitle("Allow Pop-Up Alerts")
                .setMessage("To automatically show the emergency countdown screen over other apps (e.g. while using WhatsApp or browsing), please enable \"Appear on top\" / \"Draw over other apps\" for MySOS Haven.")
                .setPositiveButton("Open Settings") { _, _ ->
                    val intent = Intent(
                        android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:${ctx.packageName}")
                    )
                    startActivity(intent)
                }
                .setNegativeButton("Later", null)
                .show()
        }
    }

    private fun loadUserData(view: View, userId: Int) {
        viewLifecycleOwner.lifecycleScope.launch {
            val user = withContext(Dispatchers.IO) {
                repository.getUser(userId).getOrNull()
            } ?: return@launch

            // Refresh displayed name from DB (in case it changed since last login)
            if (user.fullName.isNotBlank()) {
                view.findViewById<TextView>(R.id.txtUserName).text = user.fullName
                sessionManager.saveUserName(user.fullName)
            }

            val createdAt = user.createdAt ?: return@launch
            val days = parseDaysSince(createdAt)
            view.findViewById<TextView>(R.id.txtProtectedDays).text = days.toString()
        }
    }

    private fun loadTrustedContacts(view: View, userId: Int) {
        viewLifecycleOwner.lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) {
                val groups = repository.getUserGroups(userId).getOrNull() ?: return@withContext 0
                val members = mutableSetOf<Int>()
                for (group in groups) {
                    val gId = group.groupId ?: continue
                    repository.getGroupMembers(gId).getOrNull()
                        ?.mapNotNull { it.userId }
                        ?.filter { it != userId }
                        ?.let { members.addAll(it) }
                }
                members.size
            }
            view.findViewById<TextView>(R.id.txtTrustedContactsCount).text = count.toString()
        }
    }

    private fun loadSafeZonesNearby(@Suppress("UNUSED_PARAMETER") view: View) {
        if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) return
        // If the shared ViewModel already has data (from SafeZone tab or a previous fetch),
        // the observer already shows the correct count — nothing to do.
        if (!safeZoneViewModel.safeZones.value.isNullOrEmpty()) return

        // No data yet — get location and trigger the shared ViewModel to fetch.
        viewLifecycleOwner.lifecycleScope.launch {
            val location = withContext(Dispatchers.IO) {
                try {
                    fusedLocationClient.lastLocation.await()
                        ?: fusedLocationClient.getCurrentLocation(
                            com.google.android.gms.location.Priority.PRIORITY_BALANCED_POWER_ACCURACY, null
                        ).await()
                } catch (e: Exception) { null }
            } ?: return@launch

            // Delegate to the shared SafeZoneViewModel — the observer in onCreateView
            // will update the count TextView automatically when results arrive.
            safeZoneViewModel.fetchNearbySafeZones(location.latitude, location.longitude)
        }
    }

    private fun parseDaysSince(createdAt: String): Int {
        val formats = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSSSSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd"
        )
        for (fmt in formats) {
            try {
                val date = SimpleDateFormat(fmt, Locale.US).parse(createdAt) ?: continue
                val diffMs = Date().time - date.time
                return TimeUnit.MILLISECONDS.toDays(diffMs).toInt().coerceAtLeast(0)
            } catch (_: Exception) {}
        }
        return 0
    }

    private fun triggerSosAlert(btnSafe: View, txtInstruction: TextView) {
        val context = requireContext()
        val userId  = sessionManager.getUserId()
        if (userId == -1) return

        btnSos?.isEnabled = false
        btnSafe.visibility = View.VISIBLE
        txtInstruction.text = "SOS ACTIVE — SENDING..."
        txtInstruction.setTextColor(resources.getColor(R.color.red_sos, null))

        val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 100, 400), -1))
        } else {
            @Suppress("DEPRECATION") vibrator.vibrate(longArrayOf(0, 400, 100, 400), -1)
        }

        ContextCompat.startForegroundService(context, Intent(context, LiveLocationService::class.java))

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val location = withContext(Dispatchers.IO) {
                    try { fusedLocationClient.lastLocation.await() } catch (e: Exception) { null }
                }
                val lat = location?.latitude  ?: 0.0
                val lng = location?.longitude ?: 0.0

                val t1Ms = com.example.mysoshaven.utils.MetricsLogger.logDetection(
                    userId, com.example.mysoshaven.utils.MetricsLogger.SCENARIO_MANUAL
                )
                val result = repository.triggerSos(userId, lat, lng, detectionT1Ms = t1Ms,
                    senderName = sessionManager.getUserName() ?: "A group member")

                if (result.isSuccess) {
                    txtInstruction.text = "SOS ACTIVE — ALERT SENT"
                    Toast.makeText(context, "SOS SIGNAL SENT!", Toast.LENGTH_SHORT).show()
                } else {
                    throw result.exceptionOrNull() ?: Exception("Unknown error")
                }

            } catch (e: Exception) {
                Log.e("HomepageFragment", "SOS failed: ${e.message}", e)
                btnSos?.isEnabled = true
                txtInstruction.text = "SOS FAILED — TAP TO RETRY"
                Toast.makeText(context, "Failed to send SOS: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun deactivateSos(btnSafe: View, txtInstruction: TextView) {
        val userId = sessionManager.getUserId()
        if (userId == -1) return

        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            repository.deactivateSos(userId)
            withContext(Dispatchers.Main) {
                btnSos?.isEnabled = true
                btnSafe.visibility = View.GONE
                txtInstruction.text = "Tap to activate emergency alert"
                txtInstruction.setTextColor(resources.getColor(R.color.textColorGrey, null))
                Toast.makeText(requireContext(), "Glad you are safe! Alerts deactivated.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        activityHandler.post(activityRunnable)
        healthHandler.post(healthRunnable)
        view?.let { fetchHealthConnectNow(it) }
        // Refresh all data every time the user comes back to this screen
        val v = view ?: return
        val userId = sessionManager.getUserId()
        if (userId != -1) {
            loadUserData(v, userId)
            loadTrustedContacts(v, userId)
            loadSafeZonesNearby(v)
        }
    }

    override fun onPause() {
        super.onPause()
        activityHandler.removeCallbacks(activityRunnable)
        healthHandler.removeCallbacks(healthRunnable)
    }

    private fun fetchHealthConnectNow(view: View) {
        if (isRefreshing) return
        isRefreshing = true

        val tvUpdated = view.findViewById<TextView>(R.id.tvHealthLastUpdated) ?: return

        // User opted out of smartwatch — skip Health Connect entirely
        if (!com.example.mysoshaven.utils.PrivacyManager.isSmartWatchEnabled(requireContext())) {
            tvUpdated.text = "Smartwatch not connected"
            isRefreshing = false
            return
        }

        tvUpdated.text = "Refreshing..."

        val manager = HealthConnectManager(requireContext())
        val userId  = sessionManager.getUserId()

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                if (!manager.isAvailable() || !manager.hasAllPermissions()) {
                    tvUpdated.text = "Health Connect not connected"
                    return@launch
                }
                val history      = withContext(Dispatchers.IO) { manager.readHeartRateHistory(minutes = 60) }
                val heartRate    = history.lastOrNull()?.second
                                   ?: withContext(Dispatchers.IO) { manager.readLatestHeartRate() }
                val steps        = withContext(Dispatchers.IO) { manager.readStepsLastFiveMinutes() }
                val motionStatus = manager.deriveMotionStatus(steps)

                heartRateHistory = history

                if (heartRate != null && userId != -1) {
                    SmartWatchDataManager.ingest(
                        context      = requireContext(),
                        userId       = userId,
                        heartRate    = heartRate,
                        acceleration = null,
                        motionStatus = motionStatus,
                        fallDetected = false
                    )
                }
                updateHealthUi(view)
            } catch (e: Exception) {
                Log.e("HomepageFragment", "Health Connect read failed", e)
                tvUpdated.text = "Could not read data"
            } finally {
                isRefreshing = false
            }
        }
    }

    private fun setupHeartRateChart(chart: LineChart) {
        val ctx = requireContext()
        val grey = ContextCompat.getColor(ctx, R.color.textColorGrey)
        val divider = ContextCompat.getColor(ctx, R.color.divider_grey)

        chart.apply {
            description.isEnabled  = false
            legend.isEnabled       = false
            setTouchEnabled(false)
            setDrawGridBackground(false)
            setNoDataText("No heart rate data yet")
            setNoDataTextColor(grey)

            xAxis.apply {
                position         = XAxis.XAxisPosition.BOTTOM
                textColor        = grey
                textSize         = 10f
                setDrawGridLines(false)
                setDrawAxisLine(false)
                labelCount       = 5
            }

            axisLeft.apply {
                textColor        = grey
                textSize         = 10f
                axisMinimum      = 40f
                axisMaximum      = 180f
                gridColor        = divider
                setDrawAxisLine(false)
            }

            axisRight.isEnabled = false
        }
    }

    private fun updateHealthUi(view: View) {
        val hr              = SmartWatchDataManager.latestHeartRate
        val tvHr            = view.findViewById<TextView>(R.id.tvHeartRate)         ?: return
        val tvStress        = view.findViewById<TextView>(R.id.tvStressLevel)       ?: return
        val ivStress        = view.findViewById<ImageView>(R.id.ivStressIcon)       ?: return
        val stressContainer = view.findViewById<android.view.ViewGroup>(R.id.stressContainer) ?: return
        val tvUpdated       = view.findViewById<TextView>(R.id.tvHealthLastUpdated) ?: return
        val chart           = view.findViewById<LineChart>(R.id.heartRateChart)     ?: return
        val ctx             = requireContext()

        // ── Chart ──────────────────────────────────────────────────────────
        if (heartRateHistory.isNotEmpty()) {
            val refMs   = heartRateHistory.first().first
            val entries = heartRateHistory.map { (ts, bpm) ->
                Entry(((ts - refMs) / 60_000f), bpm.toFloat())
            }

            chart.xAxis.valueFormatter = object : ValueFormatter() {
                override fun getFormattedValue(value: Float): String {
                    val ts = refMs + (value * 60_000).toLong()
                    return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts))
                }
            }

            val dataSet = LineDataSet(entries, "HR").apply {
                color               = ContextCompat.getColor(ctx, R.color.red_sos)
                lineWidth           = 2f
                circleRadius        = 3f
                setCircleColor(ContextCompat.getColor(ctx, R.color.red_sos))
                circleHoleColor     = ContextCompat.getColor(ctx, R.color.white)
                setDrawValues(false)
                mode                = LineDataSet.Mode.CUBIC_BEZIER
                setDrawFilled(true)
                fillColor           = ContextCompat.getColor(ctx, R.color.red_sos)
                fillAlpha           = 30
            }

            chart.data = LineData(dataSet)
            chart.animateX(500)
            chart.invalidate()
        } else {
            chart.clear()
        }

        // ── Stats ──────────────────────────────────────────────────────────
        if (hr == null) {
            tvHr.text = "-- BPM"
            tvStress.text = "--"
            tvStress.setTextColor(ContextCompat.getColor(ctx, R.color.textColorGrey))
            stressContainer.setBackgroundResource(R.drawable.bg_pill_grey_light)
            ivStress.setColorFilter(ContextCompat.getColor(ctx, R.color.textColorGrey))
            tvUpdated.text = "Waiting for Mi Fitness sync..."
            return
        }

        tvHr.text = "$hr BPM"

        // Factor in current activity — high HR during exercise is NOT stress
        val motion = LiveLocationService.currentActivity
        val isActive = motion == "RUNNING" || motion == "WALKING" || motion == "ON_BICYCLE"

        data class StressStyle(val label: String, val containerBg: Int, val colorRes: Int)
        val style = when {
            isActive  -> StressStyle("Exercise", R.drawable.bg_pill_blue_light,   R.color.blue_primary)
            hr <= 59  -> StressStyle("Resting",  R.drawable.bg_pill_green_light,  R.color.green_safe)
            hr <= 80  -> StressStyle("Normal",   R.drawable.bg_pill_green_light,  R.color.green_safe)
            hr <= 100 -> StressStyle("Elevated", R.drawable.bg_pill_yellow_light, R.color.orange_moving)
            else      -> StressStyle("High",     R.drawable.bg_pill_red_light,    R.color.red_sos)
        }

        tvStress.text = style.label
        tvStress.setTextColor(ContextCompat.getColor(ctx, style.colorRes))
        stressContainer.setBackgroundResource(style.containerBg)
        ivStress.setColorFilter(ContextCompat.getColor(ctx, style.colorRes))

        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        tvUpdated.text = "Updated $time · Last 1 hour"
    }

    private fun updateActivityStatusUi(view: View) {
        val activity = LiveLocationService.currentActivity
        val icon   = view.findViewById<ImageView>(R.id.ivActivityIcon)
        val label  = view.findViewById<TextView>(R.id.tvActivityLabel)
        val badge  = view.findViewById<TextView>(R.id.tvActivityBadge)

        data class ActivityStyle(
            val labelText: String,
            val iconRes: Int,
            val bgRes: Int,
            val tintColor: Int
        )

        val ctx = requireContext()
        val style = when (activity) {
            "WALKING"    -> ActivityStyle("Walking",    R.drawable.ic_walking,       R.drawable.bg_pill_green_light,  ContextCompat.getColor(ctx, R.color.green_safe))
            "RUNNING"    -> ActivityStyle("Running",    R.drawable.ic_running,       R.drawable.bg_pill_red_light,    ContextCompat.getColor(ctx, R.color.red_sos))
            "IN_VEHICLE" -> ActivityStyle("In Vehicle", R.drawable.ic_driving,       R.drawable.bg_pill_blue_light,   ContextCompat.getColor(ctx, R.color.blue_primary))
            "ON_BICYCLE" -> ActivityStyle("Cycling",    R.drawable.ic_nav_live,      R.drawable.bg_pill_purple_light, ContextCompat.getColor(ctx, R.color.primaryPurple))
            "STILL"      -> ActivityStyle("Stationary", R.drawable.ic_nav_home,     R.drawable.bg_pill_grey_light,   ContextCompat.getColor(ctx, R.color.textColorGrey))
            else         -> ActivityStyle("Detecting…", R.drawable.ic_shield_outline,R.drawable.bg_pill_grey_light,   ContextCompat.getColor(ctx, R.color.textColorGrey))
        }

        label.text = style.labelText
        icon.setImageResource(style.iconRes)
        icon.setBackgroundResource(style.bgRes)
        icon.imageTintList = android.content.res.ColorStateList.valueOf(style.tintColor)
        badge.setTextColor(style.tintColor)
    }
}
