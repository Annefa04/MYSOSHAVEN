package com.example.mysoshaven.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class Group(
    @SerialName("group_id") val groupId: Int? = null,
    @SerialName("group_name") val groupName: String = "",
    @SerialName("created_by") val createdBy: Int? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("invite_token") val inviteToken: String? = null
)
