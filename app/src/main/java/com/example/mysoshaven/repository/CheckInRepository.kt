package com.example.mysoshaven.repository

import android.util.Log
import com.example.mysoshaven.data.model.Group
import com.example.mysoshaven.data.model.SavedPlace
import com.example.mysoshaven.network.SupabaseClient
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class CheckInRepository {

    private val client = SupabaseClient.client
    private val tag = "CheckInRepository"

    suspend fun getSavedPlaces(userId: Int): Result<List<SavedPlace>> {
        return withContext(Dispatchers.IO) {
            try {
                val places = client.from("saved_places")
                    .select { filter { eq("user_id", userId) } }
                    .decodeList<SavedPlace>()
                Result.success(places)
            } catch (e: Exception) {
                Log.e(tag, "getSavedPlaces error", e)
                Result.failure(e)
            }
        }
    }

    suspend fun addSavedPlace(
        userId: Int,
        name: String,
        address: String,
        latitude: Double,
        longitude: Double,
        radiusMeters: Int = 500
    ): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                client.from("saved_places").insert(
                    buildJsonObject {
                        put("user_id", userId)
                        put("name", name)
                        put("address", address)
                        put("latitude", latitude)
                        put("longitude", longitude)
                        put("radius_meters", radiusMeters)
                    }
                )
                Result.success(Unit)
            } catch (e: Exception) {
                Log.e(tag, "addSavedPlace error", e)
                Result.failure(e)
            }
        }
    }

    suspend fun getGroupMembersSavedPlaces(userIds: List<Int>): Result<List<com.example.mysoshaven.data.model.SavedPlace>> {
        return withContext(Dispatchers.IO) {
            if (userIds.isEmpty()) return@withContext Result.success(emptyList())
            try {
                val places = client.from("saved_places")
                    .select { filter { isIn("user_id", userIds) } }
                    .decodeList<com.example.mysoshaven.data.model.SavedPlace>()
                Result.success(places)
            } catch (e: Exception) {
                Log.e(tag, "getGroupMembersSavedPlaces error", e)
                Result.failure(e)
            }
        }
    }

    suspend fun deleteSavedPlace(placeId: Int): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                client.from("saved_places").delete {
                    filter { eq("id", placeId) }
                }
                Result.success(Unit)
            } catch (e: Exception) {
                Log.e(tag, "deleteSavedPlace error", e)
                Result.failure(e)
            }
        }
    }

    suspend fun broadcastCheckIn(
        userId: Int,
        userName: String,
        placeName: String,
        latitude: Double,
        longitude: Double,
        groups: List<Group>
    ) {
        val payload = buildJsonObject {
            put("user_id", userId)
            put("user_name", userName)
            put("place_name", placeName)
            put("latitude", latitude)
            put("longitude", longitude)
        }
        for (group in groups) {
            val gId = group.groupId ?: continue
            try {
                val channel = client.realtime.channel("sos_broadcast_$gId")
                if (channel.status.value != RealtimeChannel.Status.SUBSCRIBED) {
                    channel.subscribe()
                }
                channel.broadcast("check_in_alert", payload)
                Log.d(tag, "Check-in broadcast sent → group $gId ($placeName)")
            } catch (e: Exception) {
                Log.e(tag, "Broadcast failed for group $gId", e)
            }
        }
    }
}
