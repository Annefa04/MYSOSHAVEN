package com.example.mysoshaven.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.mysoshaven.data.model.Group
import com.example.mysoshaven.data.model.User
import com.example.mysoshaven.data.model.UserLocation
import kotlinx.coroutines.flow.asStateFlow
import com.example.mysoshaven.repository.LiveLocationRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class LiveLocationViewModel(private val repository: LiveLocationRepository) : ViewModel() {

    private val _groupsState = MutableStateFlow<LiveLocationState<List<Group>>>(LiveLocationState.Idle)
    val groupsState: StateFlow<LiveLocationState<List<Group>>> = _groupsState

    private val _groupDataState = MutableStateFlow<LiveLocationState<GroupData>>(LiveLocationState.Idle)
    val groupDataState: StateFlow<LiveLocationState<GroupData>> = _groupDataState

    private val _updateLocationState = MutableStateFlow<LiveLocationState<Unit>>(LiveLocationState.Idle)
    val updateLocationState: StateFlow<LiveLocationState<Unit>> = _updateLocationState

    private val _selfUser = MutableStateFlow<User?>(null)
    val selfUser: StateFlow<User?> = _selfUser.asStateFlow()

    fun loadSelfUser(userId: Int) {
        viewModelScope.launch {
            _selfUser.value = repository.getUser(userId).getOrNull()
        }
    }

    fun loadGroups(userId: Int) {
        _groupsState.value = LiveLocationState.Loading
        viewModelScope.launch {
            val result = repository.getUserGroups(userId)
            if (result.isSuccess) {
                _groupsState.value = LiveLocationState.Success(result.getOrNull() ?: emptyList())
            } else {
                _groupsState.value = LiveLocationState.Error(result.exceptionOrNull()?.message ?: "Unknown error fetching groups")
            }
        }
    }

    // Member list cached per group — only re-fetched when the group changes.
    // Locations (which change every 5 s) are always fetched fresh.
    private var cachedGroupId: Int = -1
    private var cachedMembers: List<User> = emptyList()

    fun fetchAndDisplayGroupData(groupId: Int, showLoading: Boolean = true) {
        if (showLoading) _groupDataState.value = LiveLocationState.Loading
        viewModelScope.launch {
            // Re-use cached members when polling the same group (saves one DB round-trip per poll)
            val members = if (groupId == cachedGroupId && cachedMembers.isNotEmpty()) {
                cachedMembers
            } else {
                val membersResult = repository.getGroupMembers(groupId)
                if (!membersResult.isSuccess) {
                    _groupDataState.value = LiveLocationState.Error(
                        membersResult.exceptionOrNull()?.message ?: "Failed to fetch members"
                    )
                    return@launch
                }
                (membersResult.getOrNull() ?: emptyList()).also {
                    cachedMembers = it
                    cachedGroupId = groupId
                }
            }

            val userIds = members.mapNotNull { it.userId }
            val locationsResult = repository.getLocationsForUsers(userIds)
            if (locationsResult.isSuccess) {
                _groupDataState.value = LiveLocationState.Success(
                    GroupData(members, locationsResult.getOrNull() ?: emptyList())
                )
            } else {
                _groupDataState.value = LiveLocationState.Error(
                    locationsResult.exceptionOrNull()?.message ?: "Failed to fetch locations"
                )
            }
        }
    }

    fun updateLocation(userId: Int, lat: Double, lng: Double, batteryLevel: Int) {
        _updateLocationState.value = LiveLocationState.Loading
        viewModelScope.launch {
            val result = repository.updateLocation(userId, lat, lng, batteryLevel)
            if (result.isSuccess) {
                _updateLocationState.value = LiveLocationState.Success(Unit)
            } else {
                _updateLocationState.value = LiveLocationState.Error(result.exceptionOrNull()?.message ?: "Unknown error updating location")
            }
        }
    }
}

data class GroupData(
    val members: List<User>,
    val locations: List<UserLocation>,
    val addresses: Map<Int, String> = emptyMap()
)

sealed class LiveLocationState<out T> {
    object Idle : LiveLocationState<Nothing>()
    object Loading : LiveLocationState<Nothing>()
    data class Success<T>(val data: T) : LiveLocationState<T>()
    data class Error(val message: String) : LiveLocationState<Nothing>()
}
