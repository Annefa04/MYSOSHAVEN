package com.example.mysoshaven.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class BiometricData(
    @SerialName("data_id") val dataId: Int? = null,
    @SerialName("user_id") val userId: Int,
    @SerialName("heart_rate") val heartRate: Int?,
    @SerialName("acceleration") val acceleration: Double?,
    @SerialName("motion_status") val motionStatus: String?,
    @SerialName("fall_detected") val fallDetected: Boolean = false,
    @SerialName("recorded_time") val recordedTime: String? = null
)
