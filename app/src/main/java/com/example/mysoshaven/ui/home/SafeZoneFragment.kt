package com.example.mysoshaven.ui.home

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.preference.PreferenceManager
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.mysoshaven.R
import com.example.mysoshaven.data.model.SafeZoneType
import com.example.mysoshaven.viewmodel.SafeZoneViewModel
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import org.osmdroid.config.Configuration
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker

class SafeZoneFragment : Fragment() {

    private lateinit var viewModel: SafeZoneViewModel
    private lateinit var mapSafeZone: MapView
    private lateinit var rvSafeZones: RecyclerView
    private lateinit var rgFilters: RadioGroup
    private lateinit var pbLoading: ProgressBar
    private lateinit var tvNoResults: TextView
    private lateinit var adapter: SafeZoneAdapter

    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private var currentUserLocation: GeoPoint? = null
    private var lastFetchTime = 0L
    // Cached icons keyed by colour hex — GradientDrawable is expensive to create, reuse across filter changes
    private val markerIconCache = mutableMapOf<String, android.graphics.drawable.GradientDrawable>()

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        Configuration.getInstance().load(requireContext(), PreferenceManager.getDefaultSharedPreferences(requireContext()))
        Configuration.getInstance().userAgentValue = "MySOSHavenApp/1.0"
        return inflater.inflate(R.layout.fragment_safe_zone, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        viewModel = ViewModelProvider(requireActivity()).get(SafeZoneViewModel::class.java)

        mapSafeZone = view.findViewById(R.id.mapSafeZone)
        rvSafeZones = view.findViewById(R.id.rvSafeZones)
        rgFilters = view.findViewById(R.id.rgFilters)
        pbLoading = view.findViewById(R.id.pbLoading)
        tvNoResults = view.findViewById(R.id.tvNoResults)

        setupMap()
        setupRecyclerView()
        setupFilters()
        setupObservers()

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(requireActivity())
        requestLocation()
    }

    private fun setupMap() {
        val mapTilerSource = org.osmdroid.tileprovider.tilesource.XYTileSource(
            "MapTiler", 0, 20, 256, ".png?key=y1iNKlF6VrRWpMujWUPl",
            arrayOf("https://api.maptiler.com/maps/streets-v2/256/")
        )
        mapSafeZone.setTileSource(mapTilerSource)
        mapSafeZone.setMultiTouchControls(true)
        mapSafeZone.controller.setZoom(13.0)
    }

    private fun setupRecyclerView() {
        adapter = SafeZoneAdapter { safeZone ->
            val gmmIntentUri = Uri.parse("google.navigation:q=${safeZone.latitude},${safeZone.longitude}")
            val mapIntent = Intent(Intent.ACTION_VIEW, gmmIntentUri)
            mapIntent.setPackage("com.google.android.apps.maps")
            if (mapIntent.resolveActivity(requireActivity().packageManager) != null) {
                startActivity(mapIntent)
            } else {
                Toast.makeText(context, "Google Maps is not installed", Toast.LENGTH_SHORT).show()
                val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/dir/?api=1&destination=${safeZone.latitude},${safeZone.longitude}"))
                startActivity(browserIntent)
            }
        }
        rvSafeZones.layoutManager = LinearLayoutManager(requireContext())
        rvSafeZones.adapter = adapter
    }

    private fun setupFilters() {
        rgFilters.setOnCheckedChangeListener { _, checkedId ->
            when (checkedId) {
                R.id.rbFilterAll -> viewModel.filterZones(null)
                R.id.rbFilterHospitals -> viewModel.filterZones(SafeZoneType.HOSPITAL)
                R.id.rbFilterPolice -> viewModel.filterZones(SafeZoneType.POLICE)
                R.id.rbFilterShelters -> viewModel.filterZones(SafeZoneType.SHELTER)
            }
        }
    }

    private fun setupObservers() {
        viewModel.safeZones.observe(viewLifecycleOwner) { zones ->
            adapter.submitList(zones)
            if (zones.isEmpty() && pbLoading.visibility == View.GONE) {
                tvNoResults.visibility = View.VISIBLE
            } else {
                tvNoResults.visibility = View.GONE
            }
            updateMapMarkers(zones)
        }

        viewModel.isLoading.observe(viewLifecycleOwner) { isLoading ->
            pbLoading.visibility = if (isLoading) View.VISIBLE else View.GONE
            if (isLoading) tvNoResults.visibility = View.GONE
        }

        viewModel.error.observe(viewLifecycleOwner) { error ->
            error?.let {
                Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun updateMapMarkers(zones: List<com.example.mysoshaven.data.model.SafeZone>) {
        mapSafeZone.overlays.clear()

        currentUserLocation?.let { userPoint ->
            val userMarker = Marker(mapSafeZone).apply {
                position = userPoint
                title    = "Current Location"
                icon     = markerIconCache.getOrPut("#3B82F6") { buildCircleIcon("#3B82F6", 40) }
            }
            mapSafeZone.overlays.add(userMarker)
        }

        for (zone in zones) {
            val marker = Marker(mapSafeZone).apply {
                position = GeoPoint(zone.latitude, zone.longitude)
                title    = zone.name
                snippet  = zone.address
                // Reuse cached icon for each unique zone type colour (3–4 types max)
                icon     = markerIconCache.getOrPut(zone.type.colorHex) { buildCircleIcon(zone.type.colorHex, 30) }
            }
            mapSafeZone.overlays.add(marker)
        }
        mapSafeZone.invalidate()
    }

    private fun buildCircleIcon(colorHex: String, sizeDp: Int): GradientDrawable {
        val density = resources.displayMetrics.density
        val px = (sizeDp * density).toInt()
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setSize(px, px)
            setColor(Color.parseColor(colorHex))
            setStroke((3 * density).toInt(), Color.WHITE)
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestLocation() {
        if (ActivityCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        // Show spinner now — permission check passed, fetch is starting
        pbLoading.visibility = View.VISIBLE
        tvNoResults.visibility = View.GONE

        fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
            .addOnSuccessListener { location ->
                if (!isAdded) return@addOnSuccessListener
                if (location == null) {
                    // GPS had no fix — hide spinner and show message
                    pbLoading.visibility = View.GONE
                    tvNoResults.text = "Could not determine your location. Try again."
                    tvNoResults.visibility = View.VISIBLE
                    return@addOnSuccessListener
                }
                lastFetchTime = System.currentTimeMillis()
                currentUserLocation = GeoPoint(location.latitude, location.longitude)
                mapSafeZone.controller.setCenter(currentUserLocation)
                updateMapMarkers(viewModel.safeZones.value ?: emptyList())
                // ViewModel sets isLoading=true immediately, so the spinner stays visible
                // until the Overpass call completes and isLoading becomes false
                viewModel.fetchNearbySafeZones(location.latitude, location.longitude)
            }
            .addOnFailureListener {
                if (!isAdded) return@addOnFailureListener
                pbLoading.visibility = View.GONE
                tvNoResults.text = "Could not determine your location. Try again."
                tvNoResults.visibility = View.VISIBLE
            }
    }

    override fun onResume() {
        super.onResume()
        mapSafeZone.onResume()
        // Refresh data if more than 5 minutes have passed since last fetch
        if (System.currentTimeMillis() - lastFetchTime > 5 * 60_000L) {
            requestLocation()
        }
    }

    override fun onPause() {
        super.onPause()
        mapSafeZone.onPause()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        mapSafeZone.onPause()
        markerIconCache.clear()
    }
}
