package com.example.mysoshaven.ui.home

import android.Manifest
import android.content.pm.PackageManager
import android.location.Geocoder
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.lifecycle.lifecycleScope
import com.example.mysoshaven.R
import com.google.android.gms.location.LocationServices
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class AddPlaceDialogFragment : BottomSheetDialogFragment() {

    var onSave: ((name: String, address: String, lat: Double, lng: Double) -> Unit)? = null

    private var selectedLat: Double? = null
    private var selectedLng: Double? = null
    private var selectedAddress: String = ""

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.dialog_add_place, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val etName    = view.findViewById<EditText>(R.id.etPlaceName)
        val tvPreview = view.findViewById<TextView>(R.id.tvLocationPreview)
        val btnSave   = view.findViewById<MaterialButton>(R.id.btnSave)
        val btnCancel = view.findViewById<MaterialButton>(R.id.btnCancel)

        view.findViewById<Chip>(R.id.chipHome).setOnClickListener   { etName.setText("Home") }
        view.findViewById<Chip>(R.id.chipSchool).setOnClickListener { etName.setText("School") }
        view.findViewById<Chip>(R.id.chipWork).setOnClickListener   { etName.setText("Work") }

        view.findViewById<MaterialButton>(R.id.btnUseCurrentLocation)
            .setOnClickListener { fetchCurrentLocation(tvPreview) }

        btnCancel.setOnClickListener { dismiss() }

        btnSave.setOnClickListener {
            val name = etName.text.toString().trim()
            val lat  = selectedLat
            val lng  = selectedLng

            if (name.isEmpty()) {
                etName.error = "Please enter a place name"
                return@setOnClickListener
            }
            if (lat == null || lng == null) {
                Toast.makeText(requireContext(), "Please select a location first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            onSave?.invoke(name, selectedAddress, lat, lng)
            dismiss()
        }
    }

    private fun fetchCurrentLocation(tvPreview: TextView) {
        if (ActivityCompat.checkSelfPermission(
                requireContext(), Manifest.permission.ACCESS_FINE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            Toast.makeText(requireContext(), "Location permission not granted", Toast.LENGTH_SHORT).show()
            return
        }

        tvPreview.setTextColor(android.graphics.Color.parseColor("#888888"))
        tvPreview.text = "Getting your location…"

        LocationServices.getFusedLocationProviderClient(requireActivity())
            .lastLocation
            .addOnSuccessListener { location ->
                if (location == null) {
                    tvPreview.text = "GPS unavailable — make sure location is on"
                    return@addOnSuccessListener
                }

                selectedLat = location.latitude
                selectedLng = location.longitude

                lifecycleScope.launch {
                    val address = withContext(Dispatchers.IO) {
                        try {
                            val geocoder = Geocoder(requireContext(), Locale.getDefault())
                            @Suppress("DEPRECATION")
                            val results = geocoder.getFromLocation(location.latitude, location.longitude, 1)
                            results?.firstOrNull()?.getAddressLine(0)
                                ?: coordsLabel(location.latitude, location.longitude)
                        } catch (e: Exception) {
                            coordsLabel(location.latitude, location.longitude)
                        }
                    }
                    selectedAddress = address
                    tvPreview.setTextColor(android.graphics.Color.parseColor("#1A7B5A"))
                    tvPreview.text = "📍 $address"
                }
            }
            .addOnFailureListener {
                tvPreview.text = "Failed to get location"
            }
    }

    private fun coordsLabel(lat: Double, lng: Double) = "%.5f, %.5f".format(lat, lng)

    companion object {
        const val TAG = "AddPlaceDialog"
    }
}
