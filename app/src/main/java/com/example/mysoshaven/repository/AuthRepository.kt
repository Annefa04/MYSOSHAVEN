package com.example.mysoshaven.repository

import com.example.mysoshaven.data.model.User
import com.example.mysoshaven.network.SupabaseClient
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.storage.storage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AuthRepository {
    private val client = SupabaseClient.client
    
    suspend fun login(email: String, password: String): Result<User> {
        return withContext(Dispatchers.IO) {
            try {
                // Querying the custom Users table instead of Supabase Auth
                val users = client.from("users")
                    .select {
                        filter {
                            eq("email", email)
                            eq("password_hash", password) // Unhashed match based on previous schema constraint assumption
                        }
                    }.decodeList<User>()

                if (users.isNotEmpty()) {
                    Result.success(users.first())
                } else {
                    Result.failure(Exception("Invalid email or password"))
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    suspend fun register(user: User): Result<User> {
        return withContext(Dispatchers.IO) {
            try {
                val newUser = client.from("users")
                    .insert(user) {
                        select() // Return the inserted row
                    }.decodeSingle<User>()
                Result.success(newUser)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    suspend fun getUserByEmail(email: String): Result<User> {
        return withContext(Dispatchers.IO) {
            try {
                val users = client.from("users")
                    .select {
                        filter {
                            eq("email", email)
                        }
                    }.decodeList<User>()

                if (users.isNotEmpty()) {
                    Result.success(users.first())
                } else {
                    Result.failure(Exception("User not found"))
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    suspend fun getUserById(userId: Int): Result<User> {
        return withContext(Dispatchers.IO) {
            try {
                val users = client.from("users")
                    .select {
                        filter {
                            eq("user_id", userId)
                        }
                    }.decodeList<User>()

                if (users.isNotEmpty()) {
                    Result.success(users.first())
                } else {
                    Result.failure(Exception("User not found"))
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    suspend fun verifyToken(token: String): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                val users = client.from("users")
                    .select { filter { eq("verification_token", token) } }
                    .decodeList<User>()

                if (users.isEmpty()) {
                    return@withContext Result.failure(Exception("Invalid or expired verification link."))
                }

                client.from("users").update(mapOf("is_verified" to true)) {
                    filter { eq("verification_token", token) }
                }
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    suspend fun updateVerificationToken(email: String, token: String): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                client.from("users").update(mapOf("verification_token" to token)) {
                    filter { eq("email", email) }
                }
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    suspend fun updatePassword(email: String, newPassword: String): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                client.from("users").update(mapOf("password_hash" to newPassword)) {
                    filter { eq("email", email) }
                }
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    suspend fun updateFcmToken(userId: Int, token: String): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                client.from("users").update(mapOf("fcm_token" to token)) {
                    filter { eq("user_id", userId) }
                }
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    suspend fun uploadProfilePicture(userId: Int, imageBytes: ByteArray, extension: String = "jpg"): Result<String> {
        return withContext(Dispatchers.IO) {
            try {
                // Unique filename per upload so it is always a fresh INSERT,
                // avoiding RLS UPDATE-policy issues on storage.objects.
                val path = "$userId/profile_${System.currentTimeMillis()}.$extension"
                client.storage.from("profile-pictures").upload(path, imageBytes)
                val url = client.storage.from("profile-pictures").publicUrl(path)
                client.from("users").update(mapOf("profile_picture_url" to url)) {
                    filter { eq("user_id", userId) }
                }
                Result.success(url)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
}
