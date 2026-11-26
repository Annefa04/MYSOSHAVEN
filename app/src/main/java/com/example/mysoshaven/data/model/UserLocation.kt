package com.example.mysoshaven.data.model

import com.example.mysoshaven.network.SupabaseClient
import io.github.jan.supabase.postgrest.from
import kotlinx.serialization.Serializable

@Serializable
data class UserLocation(
    val user_id: Int,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val battery_level: Int? = null,
    val updated_at: String? = null,
    val is_sos: Boolean? = false,
    val distance: Double? = null,
    val moving_time: Long? = null,
    val activity_type: String? = "STILL"
)

