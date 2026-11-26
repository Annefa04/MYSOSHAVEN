package com.example.mysoshaven.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class GroupMember(
    @SerialName("member_id") val memberId: Int? = null,
    @SerialName("group_id") val groupId: Int = 0,
    @SerialName("user_id") val userId: Int = 0,
    @SerialName("role") val role: String = "Member",
    @SerialName("joined_at") val joinedAt: String? = null
)
