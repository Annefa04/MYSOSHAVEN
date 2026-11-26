package com.example.mysoshaven.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SavedPlace(
    val id: Int? = null,
    @SerialName("user_id") val userId: Int,
    val name: String,
    val address: String? = null,
    val latitude: Double,
    val longitude: Double,
    @SerialName("radius_meters") val radiusMeters: Int = 500,
    @SerialName("created_at") val createdAt: String? = null
)
