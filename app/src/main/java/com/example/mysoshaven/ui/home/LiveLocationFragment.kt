package com.example.mysoshaven.ui.home

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.preference.PreferenceManager
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import coil.imageLoader
import coil.request.ImageRequest
import android.widget.TextView
import com.example.mysoshaven.R
import com.example.mysoshaven.data.model.UserLocation
import com.example.mysoshaven.repository.CheckInRepository
import com.example.mysoshaven.repository.LiveLocationRepository
import com.example.mysoshaven.service.HealthConnectManager
import com.example.mysoshaven.service.LiveLocationService
import com.example.mysoshaven.service.SmartWatchDataManager
import com.example.mysoshaven.utils.PrivacyManager
import com.example.mysoshaven.utils.SessionManager
import com.example.mysoshaven.viewmodel.LiveLocationState
import com.example.mysoshaven.viewmodel.LiveLocationViewModel
import com.google.android.gms.location.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker

class LiveLocationFragment : Fragment() {

    private lateinit var mapView: MapView
    private lateinit var spinnerGroup: android.widget.Spinner
    private lateinit var rvPeopleList: androidx.recyclerview.widget.RecyclerView
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var selfLocationCallback: LocationCallback
    private var tvNotificationBadge: android.widget.TextView? = null
    private var latestLocations: List<UserLocation> = emptyList()
    private var latestMembers: List<com.example.mysoshaven.data.model.User> = emptyList()

    private var userId: Int = -1
    private val groupMarkers = mutableMapOf<Int, Marker>()
    private var selfMarker: Marker? = null

    private val viewModel = LiveLocationViewModel(LiveLocationRepository())
    private val checkInRepository = CheckInRepository()

    private val peopleAdapter = PeopleLocationAdapter()
    private var currentGroups = listOf<com.example.mysoshaven.data.model.Group>()
    private var selectedGroupId: Int? = null
    private val addressCache = mutableMapOf<Int, String>()
    private var selfUser: com.example.mysoshaven.data.model.User? = null

    // Saved-place markers — separate from live-location person markers
    private val savedPlaceMarkers = mutableListOf<Marker>()
    private var lastSavedPlacesGroupId: Int? = null

    private val profileBitmapCache = mutableMapOf<Int, Bitmap>()

    private var tvLiveHeartRate: TextView? = null
    private var tvLiveStress: TextView? = null
    private val heartRateHandler = Handler(Looper.getMainLooper())
    private val heartRateRunnable = object : Runnable {
        override fun run() {
            fetchAndShowHeartRate()
            heartRateHandler.postDelayed(this, 3_600_000)  // 1 hour
        }
    }

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val fineGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] ?: false
        val coarseGranted = permissions[Manifest.permission.ACCESS_COARSE_LOCATION] ?: false
        if (fineGranted || coarseGranted) {
            centerMapOnUser()
            startLiveLocationService()
        }
    }

    private fun startLiveLocationService() {
        val intent = android.content.Intent(requireContext(), LiveLocationService::class.java)
        ContextCompat.startForegroundService(requireContext(), intent)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val view = inflater.inflate(R.layout.fragment_live_location, container, false)
        mapView = view.findViewById(R.id.mapView)
        spinnerGroup = view.findViewById(R.id.spinnerGroup)
        rvPeopleList = view.findViewById(R.id.rvPeopleList)
        tvNotificationBadge = view.findViewById(R.id.tvNotificationBadge)
        tvLiveHeartRate = view.findViewById(R.id.tvLiveHeartRate)
        tvLiveStress    = view.findViewById(R.id.tvLiveStress)

        rvPeopleList.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(requireContext())
        rvPeopleList.adapter = peopleAdapter

        // Using class-level currentGroups

        view.findViewById<View>(R.id.btnCheckIn).setOnClickListener {
            parentFragmentManager.beginTransaction()
                .replace(R.id.fragmentContainer, SavedPlacesFragment())
                .addToBackStack(null)
                .commit()
        }

        view.findViewById<View>(R.id.tvViewCircle).setOnClickListener {
            val bsView = view.findViewById<View>(R.id.bottomSheet)
            val behavior = com.google.android.material.bottomsheet.BottomSheetBehavior.from(bsView)
            behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        }

        view.findViewById<View>(R.id.btnMessageGroup).setOnClickListener {
            tvNotificationBadge?.visibility = View.GONE
            openNotificationsPanel()
        }
        
        peopleAdapter.setOnItemClickListener { location ->
            showPersonDetail(
                userId       = location.user_id,
                lat          = location.latitude,
                lng          = location.longitude,
                battery      = location.battery_level ?: -1,
                activityType = location.activity_type ?: "STILL"
            )
        }

        view.findViewById<View>(R.id.fabMyLocation).setOnClickListener {
            centerMapOnUser()
        }

        val sessionManager = SessionManager(requireContext())
        userId = sessionManager.getUserId()
        if (userId == -1) userId = 5 

        Configuration.getInstance().load(requireContext(), PreferenceManager.getDefaultSharedPreferences(requireContext()))
        Configuration.getInstance().userAgentValue = "MySOSHavenApp/1.0"
        val mapTilerSource = org.osmdroid.tileprovider.tilesource.XYTileSource(
            "MapTiler", 0, 20, 256, ".png?key=y1iNKlF6VrRWpMujWUPl",
            arrayOf("https://api.maptiler.com/maps/streets-v2/256/")
        )
        mapView.setTileSource(mapTilerSource)
        mapView.setMultiTouchControls(true)
        mapView.controller.setZoom(15.0)

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(requireContext())
        
        if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            centerMapOnUser()
            startLiveLocationService()
        } else {
            val permissionsToRequest = mutableListOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                permissionsToRequest.add(Manifest.permission.ACTIVITY_RECOGNITION)
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
            }
            requestPermissionLauncher.launch(permissionsToRequest.toTypedArray())
        }
        
        observeViewModel()
        viewModel.loadGroups(userId)
        viewModel.loadSelfUser(userId)
        startGroupLocationPolling()

        // Configure BottomSheet
        val bottomSheet = view.findViewById<View>(R.id.bottomSheet)
        val behavior = com.google.android.material.bottomsheet.BottomSheetBehavior.from(bottomSheet)
        behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_COLLAPSED

        return view

    }

    private fun updateNotificationBadge(locations: List<UserLocation>) {
        val hasLowBattery = locations.any { loc ->
            loc.user_id != userId && loc.battery_level != null && loc.battery_level < 10
        }
        tvNotificationBadge?.visibility = if (hasLowBattery) View.VISIBLE else View.GONE
    }

    private fun openNotificationsPanel() {
        lifecycleScope.launch {
            val items = mutableListOf<AlertNotification>()

            // 1. Low battery alerts from the already-loaded location data
            val memberMap = latestMembers.associateBy { it.userId }
            latestLocations
                .filter { it.user_id != userId && it.battery_level != null && it.battery_level < 10 }
                .forEach { loc ->
                    val name = memberMap[loc.user_id]?.fullName ?: "Group member"
                    items += AlertNotification(
                        id         = "bat_${loc.user_id}",
                        type       = AlertNotification.Type.LOW_BATTERY,
                        personName = name,
                        body       = "Battery critically low — ${loc.battery_level ?: 0}%",
                        timeText   = peopleAdapter.getTimeAgo(loc.user_id) ?: ""
                    )
                }

            // 2. Active SOS alerts for group members
            val memberIds = latestMembers.mapNotNull { it.userId }.filter { it != userId }
            if (memberIds.isNotEmpty()) {
                val sosAlerts = withContext(Dispatchers.IO) {
                    LiveLocationRepository().getActiveSosAlerts(memberIds).getOrNull() ?: emptyList()
                }
                sosAlerts.forEach { alert ->
                    val name = memberMap[alert.userId]?.fullName ?: "Group member"
                    val timeLabel = alert.alertTime?.let { formatAlertTime(it) } ?: "Just now"
                    items += AlertNotification(
                        id         = "sos_${alert.alertId ?: alert.userId}",
                        type       = AlertNotification.Type.SOS,
                        personName = name,
                        body       = "SOS alert triggered (${alert.alertType})",
                        timeText   = timeLabel
                    )
                }
            }

            NotificationsBottomSheetFragment
                .newInstance(items)
                .show(childFragmentManager, "Notifications")
        }
    }

    private fun formatAlertTime(iso: String): String {
        return try {
            val fmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.getDefault())
            fmt.timeZone = java.util.TimeZone.getTimeZone("UTC")
            val date = fmt.parse(iso) ?: return "Just now"
            val diffMs = System.currentTimeMillis() - date.time
            val mins = diffMs / 60_000
            when {
                mins < 1  -> "Just now"
                mins < 60 -> "${mins}m ago"
                else      -> "${mins / 60}h ago"
            }
        } catch (e: Exception) { "Just now" }
    }

    private fun getBatteryLevel(): Int {
        val intent = requireContext().registerReceiver(
            null,
            android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)
        )
        if (intent != null) {
            val level = intent.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1)
            if (level >= 0 && scale > 0) return (level * 100 / scale.toFloat()).toInt().coerceIn(0, 100)
        }
        val bm = requireContext().getSystemService(android.content.Context.BATTERY_SERVICE) as android.os.BatteryManager
        val raw = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return if (raw in 0..100) raw else 50
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.groupsState.collect { state ->
                when (state) {
                    is LiveLocationState.Success -> {
                        currentGroups = state.data
                        val groupNames = currentGroups.map { it.groupName }.toMutableList()

                        if (groupNames.isEmpty()) {
                            groupNames.add("No Groups")
                            selfUser?.let { showSelfWithoutGroup(it) }
                        }

                        val spinnerAdapter = android.widget.ArrayAdapter(requireContext(), R.layout.spinner_item_group, groupNames)
                        spinnerAdapter.setDropDownViewResource(R.layout.spinner_dropdown_item_group)

                        // Remove listener while rebuilding to avoid double-fire
                        spinnerGroup.onItemSelectedListener = null
                        spinnerGroup.adapter = spinnerAdapter

                        // Restore previously selected group; default to 0 if it no longer exists
                        val restoreIndex = if (selectedGroupId != null)
                            currentGroups.indexOfFirst { it.groupId == selectedGroupId }.coerceAtLeast(0)
                        else 0

                        // post() defers until after the layout pass so setSelection fires exactly once
                        spinnerGroup.post {
                            spinnerGroup.setSelection(restoreIndex, false)
                            spinnerGroup.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                                    if (currentGroups.isNotEmpty() && position < currentGroups.size) {
                                        val newGroupId = currentGroups[position].groupId
                                        if (newGroupId != selectedGroupId) {
                                            // Group actually changed — stale addresses no longer valid
                                            addressCache.clear()
                                        }
                                        selectedGroupId = newGroupId
                                        selectedGroupId?.let { viewModel.fetchAndDisplayGroupData(it) }
                                    }
                                }
                                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                            }
                            // setSelection() is called BEFORE the listener is attached above,
                            // so onItemSelected never fires for the initial selection.
                            // Trigger the first fetch explicitly here when loading for the first time.
                            if (selectedGroupId == null && currentGroups.isNotEmpty()) {
                                selectedGroupId = currentGroups[restoreIndex].groupId
                                selectedGroupId?.let { viewModel.fetchAndDisplayGroupData(it) }
                            }
                        }
                    }
                    is LiveLocationState.Error -> {
                        Toast.makeText(requireContext(), "Error loading groups: ${state.message}", Toast.LENGTH_LONG).show()
                    }
                    else -> {}
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.groupDataState.collect { state ->
                when (state) {
                    is LiveLocationState.Success -> {
                        val data = state.data
                        val displayLocations = applyLocationSharingPrivacy(data.locations)
                        latestLocations = displayLocations
                        latestMembers   = data.members

                        // Show map markers and people list immediately — don't block on geocoding
                        peopleAdapter.setData(data.members, displayLocations, addressCache.toMap())
                        fetchGroupHeartRates()
                        updateMapMarkers(data.members, displayLocations)
                        updateNotificationBadge(displayLocations)
                        if (selectedGroupId != lastSavedPlacesGroupId) {
                            lastSavedPlacesGroupId = selectedGroupId
                            loadGroupSavedPlaces(data.members)
                        }

                        // Geocode only addresses not already cached; do it on IO in the
                        // background so the map is never held hostage to network latency.
                        // Capture context now (Main thread) so the IO block stays safe if
                        // the fragment detaches mid-geocode.
                        val toGeocode = displayLocations.filter { !addressCache.containsKey(it.user_id) }
                        if (toGeocode.isNotEmpty()) {
                            val ctx = requireContext()
                            viewLifecycleOwner.lifecycleScope.launch {
                                val newAddresses = withContext(Dispatchers.IO) {
                                    val geocoder = android.location.Geocoder(ctx, java.util.Locale.getDefault())
                                    val results = mutableMapOf<Int, String>()
                                    toGeocode.forEach { loc ->
                                        results[loc.user_id] = try {
                                            val addresses = geocoder.getFromLocation(loc.latitude, loc.longitude, 1)
                                            if (!addresses.isNullOrEmpty()) {
                                                val addr = addresses[0]
                                                val knownName = addr.featureName
                                                val locality = addr.locality ?: addr.subAdminArea
                                                if (knownName != null && locality != null && knownName != locality)
                                                    "$knownName, $locality"
                                                else
                                                    knownName ?: locality ?: "Unknown Area"
                                            } else "Location unknown"
                                        } catch (e: Exception) {
                                            "Lat: ${String.format(java.util.Locale.US, "%.2f", loc.latitude)}, Lng: ${String.format(java.util.Locale.US, "%.2f", loc.longitude)}"
                                        }
                                    }
                                    results
                                }
                                // Back on Main — merge resolved addresses and refresh list rows
                                addressCache.putAll(newAddresses)
                                if (isAdded) {
                                    peopleAdapter.setData(latestMembers, latestLocations, addressCache.toMap())
                                }
                            }
                        }
                    }
                    is LiveLocationState.Error -> {
                        Toast.makeText(requireContext(), "Error fetching location: ${state.message}", Toast.LENGTH_LONG).show()
                    }
                    else -> {}
                }
            }
        }
        
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.updateLocationState.collect { state ->
                when (state) {
                    is LiveLocationState.Error -> {
                        Toast.makeText(requireContext(), "Error saving GPS: ${state.message}", Toast.LENGTH_LONG).show()
                    }
                    else -> {}
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.selfUser.collect { user ->
                if (user != null) {
                    selfUser = user
                    // If the user has no groups yet, show just themselves
                    if (currentGroups.isEmpty()) {
                        showSelfWithoutGroup(user)
                    }
                }
            }
        }
    }

    private fun startGroupLocationPolling() {
        // Use viewLifecycleOwner so this loop is cancelled when the view is destroyed
        // (tab switch), preventing duplicate loops from accumulating on each return.
        viewLifecycleOwner.lifecycleScope.launch {
            while (true) {
                delay(5000)
                selectedGroupId?.let { viewModel.fetchAndDisplayGroupData(it, showLoading = false) }
            }
        }
    }

    private fun showSelfWithoutGroup(user: com.example.mysoshaven.data.model.User) {
        if (androidx.core.app.ActivityCompat.checkSelfPermission(
                requireContext(), android.Manifest.permission.ACCESS_FINE_LOCATION
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return

        fun renderSelf(loc: android.location.Location) {
            if (!isAdded) return
            val battery = getBatteryLevel()
            val ts = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US)
                .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                .format(java.util.Date())
            val selfLocation = com.example.mysoshaven.data.model.UserLocation(
                user_id       = userId,
                latitude      = loc.latitude,
                longitude     = loc.longitude,
                battery_level = battery,
                updated_at    = ts,
                activity_type = "STILL"
            )
            val displayLocations = applyLocationSharingPrivacy(listOf(selfLocation))
            updateMapMarkers(listOf(user), displayLocations)
            peopleAdapter.setData(listOf(user), displayLocations)
        }

        fusedLocationClient.lastLocation.addOnSuccessListener { loc ->
            if (loc != null) {
                renderSelf(loc)
            } else {
                // First open — no cached fix, request a fresh one
                fusedLocationClient.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
                    .addOnSuccessListener { freshLoc ->
                        if (freshLoc != null) renderSelf(freshLoc)
                    }
            }
        }
    }

    private fun showPersonDetail(
        userId: Int,
        lat: Double,
        lng: Double,
        battery: Int,
        activityType: String
    ) {
        // Zoom map to that person
        mapView.controller.animateTo(GeoPoint(lat, lng))
        mapView.controller.setZoom(18.0)

        val userName          = groupMarkers[userId]?.title ?: "Member"
        val address           = peopleAdapter.getAddress(userId)  ?: "Location unknown"
        val timeText          = peopleAdapter.getTimeAgo(userId)  ?: "Active now"
        val phone             = peopleAdapter.getPhoneNumber(userId) ?: ""
        val profilePictureUrl = latestMembers.firstOrNull { it.userId == userId }?.profilePictureUrl

        val detailSheet = PersonDetailBottomSheetFragment.newInstance(
            userName, address, timeText, battery, phone, activityType, profilePictureUrl,
            heartRate = peopleAdapter.getHeartRate(userId)
        )

        val bsView   = requireView().findViewById<View>(R.id.bottomSheet)
        val behavior = com.google.android.material.bottomsheet.BottomSheetBehavior.from(bsView)

        detailSheet.onDismiss = {
            behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_COLLAPSED
        }

        behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_COLLAPSED
        detailSheet.show(childFragmentManager, "PersonDetail")
    }

    private fun updateMapMarkers(members: List<com.example.mysoshaven.data.model.User>, locations: List<com.example.mysoshaven.data.model.UserLocation>) {
        // Filter out 0,0 coordinates — these come from rows where lat/lng were null in DB
        // and were coerced to 0.0 by the serializer; placing them on the map would show
        // a marker in the Atlantic Ocean off Africa.
        val locationMap = locations
            .filter { it.latitude != 0.0 || it.longitude != 0.0 }
            .associateBy { it.user_id }

        val currentUserIds = members.mapNotNull { it.userId }
        groupMarkers.keys.filter { it !in currentUserIds }.forEach { key ->
            mapView.overlays.remove(groupMarkers.remove(key))
        }

        members.forEach { user ->
            val uId = user.userId ?: return@forEach
            val loc  = locationMap[uId] ?: return@forEach

            val marker = groupMarkers.getOrPut(uId) {
                Marker(mapView).also {
                    it.title = user.fullName
                    it.setInfoWindow(null)
                    mapView.overlays.add(it)
                }
            }
            marker.position = GeoPoint(loc.latitude, loc.longitude)

            val (statusText, isOffline) = PeopleLocationAdapter.locationStatus(
                loc.updated_at, loc.battery_level
            )
            // For the current user's own marker, use the local real-time activity state
            // (same source as the homepage badge) instead of waiting for the DB round-trip.
            val effectiveActivity = if (uId == userId)
                LiveLocationService.currentActivity
            else
                loc.activity_type ?: "STILL"

            marker.icon = createCustomMarkerDrawable(
                name          = user.fullName,
                statusText    = statusText,
                batteryLevel  = loc.battery_level ?: -1,
                activityType  = effectiveActivity,
                isOffline     = isOffline,
                profileBitmap = profileBitmapCache[uId]
            )

            val snapLoc = loc
            marker.setOnMarkerClickListener { _, _ ->
                showPersonDetail(
                    userId       = uId,
                    lat          = snapLoc.latitude,
                    lng          = snapLoc.longitude,
                    battery      = snapLoc.battery_level ?: -1,
                    activityType = if (uId == userId) LiveLocationService.currentActivity else (snapLoc.activity_type ?: "STILL")
                )
                true
            }
        }
        mapView.invalidate()

        // Async-load profile pictures not yet in cache, then refresh markers.
        // Use latestLocations (always current) instead of the captured locationMap,
        // which may be stale by the time the bitmap finishes downloading and would
        // roll back the activity_type to an old value.
        val toLoad = members.filter { u ->
            u.userId != null && !u.profilePictureUrl.isNullOrEmpty() && !profileBitmapCache.containsKey(u.userId)
        }
        if (toLoad.isNotEmpty()) {
            viewLifecycleOwner.lifecycleScope.launch {
                for (user in toLoad) {
                    val bitmap = loadProfileBitmap(user.profilePictureUrl!!) ?: continue
                    val uId = user.userId ?: continue
                    profileBitmapCache[uId] = bitmap
                    val loc = latestLocations.firstOrNull { it.user_id == uId } ?: continue
                    val marker = groupMarkers[uId] ?: continue
                    val (statusText, isOffline) = PeopleLocationAdapter.locationStatus(loc.updated_at, loc.battery_level)
                    val effectiveActivity = if (uId == userId)
                        LiveLocationService.currentActivity
                    else
                        loc.activity_type ?: "STILL"
                    marker.icon = createCustomMarkerDrawable(
                        name          = user.fullName,
                        statusText    = statusText,
                        batteryLevel  = loc.battery_level ?: -1,
                        activityType  = effectiveActivity,
                        isOffline     = isOffline,
                        profileBitmap = bitmap
                    )
                    mapView.invalidate()
                }
            }
        }
    }

    private suspend fun loadProfileBitmap(url: String): Bitmap? {
        return try {
            val request = ImageRequest.Builder(requireContext())
                .data(url)
                .size(128)
                .allowHardware(false)  // must be software bitmap for Canvas rendering
                .build()
            val result = requireContext().imageLoader.execute(request)
            (result.drawable as? BitmapDrawable)?.bitmap
        } catch (e: Exception) {
            null
        }
    }

    private fun makeCircularBitmap(src: Bitmap): Bitmap {
        // Canvas cannot draw hardware-backed bitmaps; copy to software first
        val sw = if (src.config == Bitmap.Config.HARDWARE) src.copy(Bitmap.Config.ARGB_8888, false) else src
        val size = minOf(sw.width, sw.height)
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        // Draw circular mask
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        // Center the source in the square canvas
        val left = (size - sw.width) / 2f
        val top = (size - sw.height) / 2f
        canvas.drawBitmap(sw, left, top, paint)
        return output
    }

    private fun activityLabel(activityType: String): String = when (activityType) {
        "IN_VEHICLE"  -> "🚗 Driving"
        "RUNNING"     -> "🏃 Running"
        "WALKING"     -> "🚶 Walking"
        "ON_BICYCLE"  -> "🚴 Cycling"
        "STILL"       -> "🧍 Still"
        else          -> "🧍 Still"
    }

    private fun activityColor(activityType: String): Int = when (activityType) {
        "IN_VEHICLE"  -> android.graphics.Color.parseColor("#170C79") // navy
        "RUNNING"     -> android.graphics.Color.parseColor("#F59E0B") // orange
        "WALKING"     -> android.graphics.Color.parseColor("#56B6C6") // teal
        "ON_BICYCLE"  -> android.graphics.Color.parseColor("#10B981") // green
        "STILL"       -> android.graphics.Color.parseColor("#9CA3AF") // grey
        else          -> android.graphics.Color.parseColor("#9CA3AF")
    }

    private fun createCustomMarkerDrawable(
        name: String,
        statusText: String,
        batteryLevel: Int,
        activityType: String = "STILL",
        isOffline: Boolean = false,
        profileBitmap: Bitmap? = null
    ): android.graphics.drawable.Drawable {
        val view = LayoutInflater.from(requireContext()).inflate(R.layout.view_custom_marker, null)

        view.findViewById<android.widget.TextView>(R.id.tvMarkerText).text = "$name • $statusText"
        val tvBattery  = view.findViewById<android.widget.TextView>(R.id.tvMarkerBattery)
        val tvActivity = view.findViewById<android.widget.TextView>(R.id.tvActivityBadge)

        val (batteryText, batteryHex) = PeopleLocationAdapter.batteryLabel(batteryLevel)
        tvBattery.text = batteryText

        if (isOffline) {
            val grey = android.graphics.Color.parseColor("#9CA3AF")
            tvBattery.backgroundTintList  = android.content.res.ColorStateList.valueOf(grey)
            tvActivity.text = "📵 Offline"
            tvActivity.backgroundTintList = android.content.res.ColorStateList.valueOf(grey)
            view.alpha = 0.55f
        } else {
            tvBattery.backgroundTintList = android.content.res.ColorStateList.valueOf(
                android.graphics.Color.parseColor(batteryHex)
            )
            tvActivity.text = activityLabel(activityType)
            tvActivity.backgroundTintList = android.content.res.ColorStateList.valueOf(
                activityColor(activityType)
            )
            view.alpha = 1f
        }

        val photoView = view.findViewById<ImageView>(R.id.ivMarkerProfilePhoto)
        if (profileBitmap != null) {
            photoView.setImageBitmap(makeCircularBitmap(profileBitmap))
            photoView.visibility = View.VISIBLE
        }

        view.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)

        val w = view.measuredWidth
        val h = view.measuredHeight
        if (w <= 0 || h <= 0) {
            // Fallback when view hasn't been laid out yet — avoids IllegalArgumentException
            return ContextCompat.getDrawable(requireContext(), R.drawable.ic_my_location)!!
        }
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        return BitmapDrawable(resources, bitmap)
    }

    private fun clearSavedPlaceMarkers() {
        savedPlaceMarkers.forEach { mapView.overlays.remove(it) }
        savedPlaceMarkers.clear()
        mapView.invalidate()
    }

    private fun loadGroupSavedPlaces(members: List<com.example.mysoshaven.data.model.User>) {
        val userIds = members.mapNotNull { it.userId }
        if (userIds.isEmpty()) return
        val memberMap = members.associateBy { it.userId }

        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val places = checkInRepository.getGroupMembersSavedPlaces(userIds).getOrNull() ?: return@launch
            withContext(Dispatchers.Main) {
                clearSavedPlaceMarkers()
                for (place in places) {
                    val ownerName = memberMap[place.userId]?.fullName ?: "Member"
                    val marker = Marker(mapView).apply {
                        position = GeoPoint(place.latitude, place.longitude)
                        title = place.name
                        setInfoWindow(null)
                        icon = ContextCompat.getDrawable(requireContext(), R.drawable.ic_my_location)
                        setOnMarkerClickListener { _, _ ->
                            android.widget.Toast.makeText(
                                requireContext(),
                                "${place.name}\n$ownerName${if (!place.address.isNullOrBlank()) "\n${place.address}" else ""}",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                            true
                        }
                    }
                    mapView.overlays.add(marker)
                    savedPlaceMarkers.add(marker)
                }
                mapView.invalidate()
            }
        }
    }

    private fun centerMapOnUser() {
        if (ActivityCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            ActivityCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        fusedLocationClient.lastLocation.addOnSuccessListener { loc ->
            if (loc != null) {
                placeUserOnMap(loc)
            } else {
                // lastLocation is null on first open — request a fresh fix instead of showing an error
                fusedLocationClient.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
                    .addOnSuccessListener { freshLoc ->
                        if (!isAdded || freshLoc == null) return@addOnSuccessListener
                        placeUserOnMap(freshLoc)
                    }
            }
        }
    }

    private fun placeUserOnMap(loc: android.location.Location) {
        val point = GeoPoint(loc.latitude, loc.longitude)
        mapView.controller.setCenter(point)
        mapView.controller.setZoom(16.0)

        if (selfMarker == null) {
            selfMarker = Marker(mapView).apply {
                title = selfUser?.fullName ?: "You"
                setInfoWindow(null)
                icon = ContextCompat.getDrawable(requireContext(), R.drawable.ic_my_location)
                mapView.overlays.add(this)
            }
        }
        selfMarker!!.position = point
        mapView.invalidate()

        // Only upload to DB when location sharing is enabled
        if (userId != -1 && PrivacyManager.isShareLocationEnabled(requireContext())) {
            lifecycleScope.launch {
                viewModel.updateLocation(userId, loc.latitude, loc.longitude, getBatteryLevel())
                selectedGroupId?.let {
                    viewModel.fetchAndDisplayGroupData(it, showLoading = false)
                }
            }
        }
    }

    private fun startSelfLocationTracking() {
        if (ActivityCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            ActivityCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        selfLocationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                val point = GeoPoint(loc.latitude, loc.longitude)
                if (selfMarker == null) {
                    selfMarker = Marker(mapView).apply {
                        title = "You"
                        setInfoWindow(null)
                        icon = ContextCompat.getDrawable(requireContext(), R.drawable.ic_my_location)
                        mapView.overlays.add(this)
                    }
                    mapView.controller.setCenter(point)
                }
                selfMarker!!.position = point
                mapView.invalidate()
            }
        }
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 3_000L)
            .setMinUpdateIntervalMillis(1_500L)
            .build()
        fusedLocationClient.requestLocationUpdates(request, selfLocationCallback, Looper.getMainLooper())
    }

    private fun stopSelfLocationTracking() {
        if (::selfLocationCallback.isInitialized) {
            fusedLocationClient.removeLocationUpdates(selfLocationCallback)
        }
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
        heartRateHandler.post(heartRateRunnable)
        if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            startSelfLocationTracking()
        }
        // Reload groups every time the user returns to this tab so newly joined
        // circles appear in the spinner without restarting the app.
        viewModel.loadGroups(userId)
        // Re-fetch current group data so markers are redrawn on the fresh MapView
        selectedGroupId?.let { viewModel.fetchAndDisplayGroupData(it, showLoading = false) }
    }

    override fun onPause() {
        super.onPause()
        mapView.onPause()
        stopSelfLocationTracking()
        heartRateHandler.removeCallbacks(heartRateRunnable)
    }

    private fun fetchAndShowHeartRate() {
        val ctx = context ?: return

        // User opted out of smartwatch — hide the overlay card
        if (!com.example.mysoshaven.utils.PrivacyManager.isSmartWatchEnabled(ctx)) {
            view?.findViewById<android.view.View>(R.id.cardLiveHeartRate)?.visibility = android.view.View.GONE
            return
        }
        view?.findViewById<android.view.View>(R.id.cardLiveHeartRate)?.visibility = android.view.View.VISIBLE

        // Show cached value immediately
        updateHeartRateCard(SmartWatchDataManager.latestHeartRate)

        // Then fetch fresh data from Health Connect
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val manager = HealthConnectManager(ctx)
                if (!manager.isAvailable() || !manager.hasAllPermissions()) return@launch
                val hr = withContext(Dispatchers.IO) { manager.readLatestHeartRate() }
                if (hr != null) {
                    SmartWatchDataManager.latestHeartRate = hr
                    updateHeartRateCard(hr)
                }
            } catch (e: Exception) { /* silently ignore */ }

            // Also refresh group members' heart rates from Supabase
            fetchGroupHeartRates()
        }
    }

    private fun fetchGroupHeartRates() {
        val memberIds = latestMembers.mapNotNull { it.userId }
        if (memberIds.isEmpty()) return
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                com.example.mysoshaven.repository.BiometricRepository()
                    .fetchLatestHeartRates(memberIds)
            }
            result.getOrNull()?.let { map ->
                if (isAdded) peopleAdapter.updateHeartRates(map)
            }
        }
    }

    private fun updateHeartRateCard(hr: Int?) {
        val ctx = context ?: return
        if (hr == null) {
            tvLiveHeartRate?.text = "-- BPM"
            tvLiveStress?.text = "--"
            tvLiveStress?.setBackgroundResource(R.drawable.bg_pill_grey_light)
            tvLiveStress?.setTextColor(ContextCompat.getColor(ctx, R.color.textColorGrey))
            return
        }

        tvLiveHeartRate?.text = "$hr BPM"

        val motion = LiveLocationService.currentActivity
        val isActive = motion == "RUNNING" || motion == "WALKING" || motion == "ON_BICYCLE"

        val (label, bgRes, colorRes) = when {
            isActive  -> Triple("Exercise", R.drawable.bg_pill_blue_light,   R.color.blue_primary)
            hr <= 59  -> Triple("Resting",  R.drawable.bg_pill_green_light,  R.color.green_safe)
            hr <= 80  -> Triple("Normal",   R.drawable.bg_pill_green_light,  R.color.green_safe)
            hr <= 100 -> Triple("Elevated", R.drawable.bg_pill_yellow_light, R.color.orange_moving)
            else      -> Triple("High",     R.drawable.bg_pill_red_light,    R.color.red_sos)
        }

        tvLiveStress?.text = label
        tvLiveStress?.setBackgroundResource(bgRes)
        tvLiveStress?.setTextColor(ContextCompat.getColor(ctx, colorRes))
    }

    override fun onDestroyView() {
        super.onDestroyView()
        // Markers hold a reference to the MapView instance. When the view is destroyed
        // and recreated on a tab switch, the new MapView.overlays is empty. Clear stale
        // marker references here so updateMapMarkers() creates fresh Marker objects and
        // adds them to the new MapView instead of silently reusing the dead ones.
        groupMarkers.clear()
        savedPlaceMarkers.clear()
        selfMarker = null
        lastSavedPlacesGroupId = null
    }

    /**
     * If share location is OFF, replaces the current user's location entry with a
     * 2-hour-old timestamp so [PeopleLocationAdapter.locationStatus] returns
     * "Last seen 2h ago" and the row renders with offline styling.
     * Other members' locations are left untouched.
     */
    private fun applyLocationSharingPrivacy(locations: List<UserLocation>): List<UserLocation> {
        if (PrivacyManager.isShareLocationEnabled(requireContext())) return locations
        return locations.map { loc ->
            if (loc.user_id == userId) loc.copy(updated_at = staleTimestamp()) else loc
        }
    }

    private fun staleTimestamp(): String {
        val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
        cal.add(java.util.Calendar.HOUR, -2)
        return java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            .format(cal.time)
    }
}
