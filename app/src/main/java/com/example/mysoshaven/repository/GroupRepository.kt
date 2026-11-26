package com.example.mysoshaven.repository

import com.example.mysoshaven.data.model.Group
import com.example.mysoshaven.data.model.GroupMember
import com.example.mysoshaven.data.model.User
import com.example.mysoshaven.network.SupabaseClient
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

class GroupRepository {
    private val client = SupabaseClient.client

    suspend fun createGroup(name: String, userId: Int): Result<Group> = withContext(Dispatchers.IO) {
        try {
            val token = UUID.randomUUID().toString().replace("-", "").take(16)
            val group = client.from("groups").insert(
                buildJsonObject {
                    put("group_name", name)
                    put("created_by", userId)
                    put("invite_token", token)
                }
            ) { select() }.decodeSingle<Group>()

            client.from("group_members").insert(
                buildJsonObject {
                    put("group_id", group.groupId!!)
                    put("user_id", userId)
                    put("role", "Admin")
                }
            )
            Result.success(group)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getGroupByToken(token: String): Result<Group?> = withContext(Dispatchers.IO) {
        try {
            val groups = client.from("groups")
                .select { filter { eq("invite_token", token) } }
                .decodeList<Group>()
            Result.success(groups.firstOrNull())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun joinGroup(groupId: Int, userId: Int): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            if (isAlreadyMember(groupId, userId)) return@withContext Result.success(Unit)
            client.from("group_members").insert(
                buildJsonObject {
                    put("group_id", groupId)
                    put("user_id", userId)
                    put("role", "Member")
                }
            )
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getMemberCount(groupId: Int): Int = withContext(Dispatchers.IO) {
        try {
            client.from("group_members")
                .select { filter { eq("group_id", groupId) } }
                .decodeList<GroupMember>().size
        } catch (e: Exception) { 0 }
    }

    suspend fun getGroupCreator(userId: Int): User? = withContext(Dispatchers.IO) {
        try {
            client.from("users")
                .select { filter { eq("user_id", userId) } }
                .decodeList<User>().firstOrNull()
        } catch (e: Exception) { null }
    }

    suspend fun isAlreadyMember(groupId: Int, userId: Int): Boolean = withContext(Dispatchers.IO) {
        try {
            client.from("group_members")
                .select { filter { eq("group_id", groupId); eq("user_id", userId) } }
                .decodeList<GroupMember>().isNotEmpty()
        } catch (e: Exception) { false }
    }
}
