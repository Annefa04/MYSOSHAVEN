package com.example.mysoshaven.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class User(
    @SerialName("user_id") val userId: Int? = null,
    @SerialName("full_name") val fullName: String = "",
    @SerialName("email") val email: String = "",
    @SerialName("password_hash") val passwordHash: String = "",
    @SerialName("phone_number") val phoneNumber: String = "",
    @SerialName("date_of_birth") val dateOfBirth: String = "",
    @SerialName("gender") val gender: String = "",
    @SerialName("street_address") val streetAddress: String = "",
    @SerialName("city") val city: String = "",
    @SerialName("postcode") val postcode: String = "",
    @SerialName("state") val state: String = "",
    @SerialName("emergency_contact_name") val emergencyContactName: String = "",
    @SerialName("emergency_relationship") val emergencyRelationship: String = "",
    @SerialName("emergency_phone") val emergencyPhone: String = "",
    @SerialName("emergency_email") val emergencyEmail: String? = null,
    @SerialName("is_verified") val isVerified: Boolean? = false,
    @SerialName("verification_token") val verificationToken: String? = null,
    @SerialName("fcm_token") val fcmToken: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("profile_picture_url") val profilePictureUrl: String? = null
)
