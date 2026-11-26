package com.example.mysoshaven.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SosAlert(
    @SerialName("alert_id") val alertId: Int? = null,
    @SerialName("user_id") val userId: Int = 0,
    @SerialName("group_id") val groupId: Int = 0,
    @SerialName("alert_type") val alertType: String = "Manual",
    @SerialName("latitude") val latitude: Double? = 0.0,
    @SerialName("longitude") val longitude: Double? = 0.0,
    @SerialName("alert_time") val alertTime: String? = null,
    @SerialName("status") val status: String = "Active"
)
