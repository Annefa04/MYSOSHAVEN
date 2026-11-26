package com.example.mysoshaven.viewmodel

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.mysoshaven.data.model.SafeZone
import com.example.mysoshaven.data.model.SafeZoneType
import com.example.mysoshaven.repository.OverpassRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class SafeZoneViewModel : ViewModel() {
    private val repository = OverpassRepository()

    private val _safeZones = MutableLiveData<List<SafeZone>>()
    val safeZones: LiveData<List<SafeZone>> = _safeZones

    private val _isLoading = MutableLiveData(false)
    val isLoading: LiveData<Boolean> = _isLoading

    private val _error = MutableLiveData<String?>()
    val error: LiveData<String?> = _error

    private var allSafeZones: List<SafeZone> = emptyList()

    fun fetchNearbySafeZones(lat: Double, lon: Double) {
        _isLoading.value = true
        _error.value = null
        viewModelScope.launch(Dispatchers.IO) {
            val result = repository.getNearbySafeZones(lat, lon, 10000)
            result.onSuccess { zones ->
                allSafeZones = zones
                _safeZones.postValue(zones)
                _isLoading.postValue(false)
            }.onFailure { e ->
                val msg = when {
                    e.message?.contains("Unable to resolve host", ignoreCase = true) == true ||
                    e.message?.contains("No address associated", ignoreCase = true) == true ->
                        "No internet connection. Check your network and try again."
                    e.message?.contains("timeout", ignoreCase = true) == true ->
                        "The map service (Overpass) is slow to respond right now. Try again shortly."
                    else ->
                        // Every configured Overpass mirror failed or returned an error —
                        // this is a third-party map-service outage, not a device connectivity
                        // issue, so don't tell the user to check their own internet.
                        "Map service is temporarily unavailable. Please try again in a moment."
                }
                _error.postValue(msg)
                _isLoading.postValue(false)
            }
        }
    }

    fun filterZones(type: SafeZoneType?) {
        if (type == null) {
            _safeZones.value = allSafeZones
        } else {
            _safeZones.value = allSafeZones.filter { it.type == type }
        }
    }
}
