package com.example.mysoshaven.repository

import com.example.mysoshaven.data.model.Group
import com.example.mysoshaven.data.model.GroupMember
import com.example.mysoshaven.data.model.SosAlert
import com.example.mysoshaven.data.model.User
import com.example.mysoshaven.data.model.UserLocation
import com.example.mysoshaven.network.SupabaseClient
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.decodeRecord
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.put
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withContext

class LiveLocationRepository(private val appContext: android.content.Context? = null) {
    private val client = SupabaseClient.client
    private var sosChannel: io.github.jan.supabase.realtime.RealtimeChannel? = null
    private val notificationService = com.example.mysoshaven.network.NotificationService()
    private val backgroundScope = kotlinx.coroutines.CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun getUserGroups(userId: Int): Result<List<Group>> {
        return withContext(Dispatchers.IO) {
            try {
                val memberships = client.from("group_members")
                    .select {
                        filter {
                            eq("user_id", userId)
                        }
                    }.decodeList<GroupMember>()
                    
                val groupIds = memberships.map { it.groupId }
                if (groupIds.isEmpty()) return@withContext Result.success(emptyList())
                
                val groups = client.from("groups")
                    .select {
                        filter {
                            isIn("group_id", groupIds)
                        }
                    }.decodeList<Group>()
                    
                Result.success(groups)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    suspend fun getGroupMembers(groupId: Int): Result<List<User>> {
        return withContext(Dispatchers.IO) {
            try {
                val memberships = client.from("group_members")
                    .select {
                        filter {
                            eq("group_id", groupId)
                        }
                    }.decodeList<GroupMember>()
                    
                val userIds = memberships.map { it.userId }
                if (userIds.isEmpty()) return@withContext Result.success(emptyList())
                
                val users = client.from("users")
                    .select {
                        filter {
                            isIn("user_id", userIds)
                        }
                    }.decodeList<User>()
                    
                Result.success(users)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    suspend fun getLocationsForUsers(userIds: List<Int>): Result<List<UserLocation>> {
        return withContext(Dispatchers.IO) {
            if (userIds.isEmpty()) return@withContext Result.success(emptyList())
            try {
                val locations = client.from("user_location")
                    .select {
                        filter {
                            isIn("user_id", userIds)
                        }
                    }.decodeList<UserLocation>()
                    
                Result.success(locations)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    // No longer using LocationUpsert data class to avoid schema mismatches

    companion object {
        private var lastLat: Double = 0.0
        private var lastLng: Double = 0.0

        private val UTC_FMT = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }

        // Group cache — shared across all repository instances so triggerSos never
        // needs a DB round-trip at the moment the SOS button is pressed.
        @Volatile var cachedGroups: List<com.example.mysoshaven.data.model.Group> = emptyList()
        @Volatile var cachedGroupsTime: Long = 0L
        private const val GROUP_CACHE_TTL_MS = 5 * 60_000L   // refresh every 5 min
    }

    suspend fun getUserName(userId: Int): String {
        return withContext(Dispatchers.IO) {
            try {
                client.from("users")
                    .select { filter { eq("user_id", userId) } }
                    .decodeList<com.example.mysoshaven.data.model.User>()
                    .firstOrNull()?.fullName ?: "A member"
            } catch (e: Exception) { "A member" }
        }
    }

    suspend fun getUser(userId: Int): Result<com.example.mysoshaven.data.model.User?> {
        return withContext(Dispatchers.IO) {
            try {
                Result.success(
                    client.from("users")
                        .select { filter { eq("user_id", userId) } }
                        .decodeList<com.example.mysoshaven.data.model.User>()
                        .firstOrNull()
                )
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    /** Call this at app start (service onCreate) to warm the group cache. */
    suspend fun preloadGroups(userId: Int) {
        val groups = getUserGroups(userId).getOrNull() ?: return
        cachedGroups     = groups
        cachedGroupsTime = System.currentTimeMillis()
        android.util.Log.d("LiveLocationRepo", "Group cache warmed: ${groups.size} groups")
    }

    suspend fun updateLocation(userId: Int, lat: Double, lng: Double, batteryLevel: Int, distance: Double = 0.0, movingTime: Long = 0L, activityType: String = "STILL"): Result<Unit> {
        lastLat = lat
        lastLng = lng
        val safeBattery = batteryLevel.coerceIn(0, 100)
        return withContext(Dispatchers.IO) {
            val ts = UTC_FMT.format(java.util.Date())

            // ── Attempt 1: full upsert with all optional fields ───────────────
            val fullOk = try {
                client.from("user_location").upsert(
                    kotlinx.serialization.json.buildJsonObject {
                        put("user_id",       userId)
                        put("latitude",      lat)
                        put("longitude",     lng)
                        put("battery_level", safeBattery)
                        put("is_sos",        false)
                        put("distance",      distance)
                        put("moving_time",   movingTime)
                        put("activity_type", activityType)
                        put("updated_at",    ts)
                    }
                ) { onConflict = "user_id" }
                true
            } catch (e: Exception) {
                android.util.Log.w("LiveLocationRepo", "Full upsert failed (${e.message}) — retrying with minimal fields")
                false
            }

            if (fullOk) return@withContext Result.success(Unit)

            // ── Attempt 2: core upsert — always includes battery + location ────────
            // battery_level and is_sos are core fields; only distance/moving_time/
            // activity_type are truly optional (may not exist in the schema).
            val coreOk = try {
                client.from("user_location").upsert(
                    kotlinx.serialization.json.buildJsonObject {
                        put("user_id",       userId)
                        put("latitude",      lat)
                        put("longitude",     lng)
                        put("battery_level", safeBattery)
                        put("is_sos",        false)
                        put("updated_at",    ts)
                    }
                ) { onConflict = "user_id" }
                android.util.Log.d("LiveLocationRepo", "Core upsert succeeded for userId=$userId")
                true
            } catch (e: Exception) {
                android.util.Log.w("LiveLocationRepo", "Core upsert failed (${e.message}) — falling back to minimal")
                false
            }

            if (coreOk) return@withContext Result.success(Unit)

            // ── Attempt 3: absolute minimal — lat/lng/timestamp only ─────────────
            return@withContext try {
                client.from("user_location").upsert(
                    kotlinx.serialization.json.buildJsonObject {
                        put("user_id",    userId)
                        put("latitude",   lat)
                        put("longitude",  lng)
                        put("updated_at", ts)
                    }
                ) { onConflict = "user_id" }
                android.util.Log.d("LiveLocationRepo", "Minimal upsert succeeded for userId=$userId")
                Result.success(Unit)
            } catch (e: Exception) {
                android.util.Log.e("LiveLocationRepo", "Minimal upsert also failed for userId=$userId: ${e.message}", e)
                Result.failure(e)
            }
        }
    }
    
    // ─── WhatsApp alerts ──────────────────────────────────────────────────────

    private suspend fun sendWhatsAppAlerts(
        sosUserId: Int,
        lat: Double,
        lng: Double,
        groups: List<com.example.mysoshaven.data.model.Group>
    ) = coroutineScope {
        // Fetch SOS user profile + all group members in parallel
        val userJob = async {
            try {
                client.from("users")
                    .select { filter { eq("user_id", sosUserId) } }
                    .decodeList<com.example.mysoshaven.data.model.User>()
                    .firstOrNull()
            } catch (e: Exception) { null }
        }
        val membersJob = async {
            groups.flatMap { group ->
                val gId = group.groupId ?: return@flatMap emptyList()
                getGroupMembers(gId).getOrNull() ?: emptyList()
            }.distinctBy { it.userId }.filter { it.userId != sosUserId }
        }

        val sosUser  = userJob.await()
        val members  = membersJob.await()
        val userName = sosUser?.fullName ?: "A MySOS Haven user"
        val mapsLink = "https://maps.google.com/?q=$lat,$lng"
        val timeStr  = java.text.SimpleDateFormat("hh:mm a, dd MMM yyyy", java.util.Locale.getDefault())
            .format(java.util.Date())

        val message = """
🚨 EMERGENCY SOS ALERT 🚨
$userName needs immediate help!

📍 Location: $mapsLink
🕐 $timeStr

Please respond immediately or call emergency services (999).

Sent via MySOS Haven
        """.trimIndent()

        val phones = mutableSetOf<String>()

        // Emergency contact — gated by the sender's own privacy/notification settings
        val whatsappEnabled = appContext?.let {
            com.example.mysoshaven.utils.PrivacyManager.isWhatsAppAlertEnabled(it)
        } ?: true
        val notifyEmergencyContact = appContext?.let {
            com.example.mysoshaven.utils.PrivacyManager.isSosAlertEnabled(it)
        } ?: true
        if (whatsappEnabled && notifyEmergencyContact) {
            sosUser?.emergencyPhone?.trim()?.takeIf { it.isNotBlank() }?.let { phones.add(it) }
        }

        // Group members — always notified; members opted in by joining the group.
        // The sender's WhatsApp privacy toggle must not silence other people's SOS alerts.
        members.forEach { m ->
            val raw = m.phoneNumber.trim()
            android.util.Log.d("LiveLocationRepo", "Member ${m.fullName} (id=${m.userId}) phone='$raw'")
            if (raw.isNotBlank()) phones.add(raw)
        }

        android.util.Log.d("LiveLocationRepo", "Sending WhatsApp SOS to ${phones.size} recipients (${members.size} group members)")

        // Send sequentially with a short delay to avoid GREEN API rate limiting.
        // Fire-and-forget — runs in backgroundScope so SOS is never blocked by WhatsApp.
        for (phone in phones) {
            val ok = notificationService.sendWhatsAppMessage(phone, message)
            android.util.Log.d("LiveLocationRepo", "WhatsApp → $phone: ${if (ok) "sent" else "failed"}")
            kotlinx.coroutines.delay(1000L) // 1 s between messages
        }
    }

    // Internal models removed - using raw JSON for maximum compatibility with SQL schema


    suspend fun triggerSos(userId: Int, lat: Double?, lng: Double?, alertType: String = "Manual", detectionT1Ms: Long = System.currentTimeMillis(), senderName: String = "A group member"): Result<Unit> {
        val currentLat = if (lat != null && lat != 0.0) lat else lastLat
        val currentLng = if (lng != null && lng != 0.0) lng else lastLng

        return withContext(Dispatchers.IO) {
            try {
                android.util.Log.d("LiveLocationRepo", "SOS triggered userId=$userId at $currentLat,$currentLng")

                // ── Resolve groups — use cache if fresh, otherwise fetch ──────────
                val groups = if (cachedGroups.isNotEmpty() &&
                    System.currentTimeMillis() - cachedGroupsTime < GROUP_CACHE_TTL_MS) {
                    android.util.Log.d("LiveLocationRepo", "Using cached groups (${cachedGroups.size})")
                    cachedGroups
                } else {
                    android.util.Log.d("LiveLocationRepo", "Cache miss — fetching groups")
                    getUserGroups(userId).getOrNull().also {
                        cachedGroups     = it ?: emptyList()
                        cachedGroupsTime = System.currentTimeMillis()
                    } ?: emptyList()
                }

                if (groups.isEmpty()) throw Exception("User is not in any group")

                val alertPayload = kotlinx.serialization.json.buildJsonObject {
                    put("user_id",   userId)
                    put("latitude",  currentLat)
                    put("longitude", currentLng)
                }

                coroutineScope {
                    // ── PHASE 1: Realtime broadcasts — fire first, fastest path to
                    //             other members' devices. Channel is pre-subscribed by
                    //             the service at startup so no subscribe() delay here.
                    val broadcastJobs = groups.map { group ->
                        async {
                            val gId = group.groupId ?: return@async
                            try {
                                val channel = client.realtime.channel("sos_broadcast_$gId")
                                if (channel.status.value !=
                                    io.github.jan.supabase.realtime.RealtimeChannel.Status.SUBSCRIBED) {
                                    channel.subscribe()
                                }
                                channel.broadcast("sos_alert", kotlinx.serialization.json.buildJsonObject {
                                    put("user_id",     userId)
                                    put("group_id",    gId)
                                    put("latitude",    currentLat)
                                    put("longitude",   currentLng)
                                    put("sender_name", senderName)
                                })
                                android.util.Log.d("LiveLocationRepo", "Broadcast → group $gId")
                            } catch (e: Exception) {
                                android.util.Log.e("LiveLocationRepo", "Broadcast failed group $gId", e)
                            }
                        }
                    }

                    // ── PHASE 2: DB writes — run in parallel with broadcasts ─────
                    val markSosJob = async {
                        try {
                            client.from("user_location").upsert(
                                kotlinx.serialization.json.buildJsonObject {
                                    put("user_id",   userId)
                                    put("latitude",  currentLat)
                                    put("longitude", currentLng)
                                    put("is_sos",    true)
                                }
                            ) { onConflict = "user_id" }
                        } catch (e: Exception) {
                            android.util.Log.e("LiveLocationRepo", "mark is_sos failed", e)
                        }
                    }

                    val insertAlertsJob = async {
                        groups.forEach { group ->
                            val gId = group.groupId ?: return@forEach
                            try {
                                client.from("sos_alerts").insert(
                                    kotlinx.serialization.json.buildJsonObject {
                                        put("user_id",    userId)
                                        put("group_id",   gId)
                                        put("alert_type", alertType)
                                        put("latitude",   currentLat)
                                        put("longitude",  currentLng)
                                        put("status",     "Active")
                                    }
                                )
                            } catch (e: Exception) {
                                android.util.Log.e("LiveLocationRepo", "sos_alerts insert failed group $gId", e)
                            }
                        }
                    }

                    // WhatsApp is fire-and-forget — don't block SOS on slow HTTP calls
                    backgroundScope.launch {
                        try { sendWhatsAppAlerts(userId, currentLat, currentLng, groups) }
                        catch (e: Exception) {
                            android.util.Log.e("LiveLocationRepo", "WhatsApp alerts failed", e)
                        }
                    }

                    // Only await the critical path: realtime broadcasts + DB writes
                    (broadcastJobs + listOf(markSosJob, insertAlertsJob)).awaitAll()
                }

                // Metric B — alert dispatched successfully, log end-to-end latency from T1
                com.example.mysoshaven.utils.MetricsLogger.logAlertDispatched(userId, detectionT1Ms, delivered = true)
                Result.success(Unit)
            } catch (e: Exception) {
                android.util.Log.e("LiveLocationRepo", "triggerSos failed", e)
                com.example.mysoshaven.utils.MetricsLogger.logAlertDispatched(userId, detectionT1Ms, delivered = false)
                Result.failure(e)
            }
        }
    }

    suspend fun getActiveSosAlerts(userIds: List<Int>): Result<List<SosAlert>> {
        return withContext(Dispatchers.IO) {
            if (userIds.isEmpty()) return@withContext Result.success(emptyList())
            try {
                val alerts = client.from("sos_alerts")
                    .select {
                        filter {
                            isIn("user_id", userIds)
                            eq("status", "Active")
                        }
                    }.decodeList<SosAlert>()
                Result.success(alerts)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    /**
     * Listens for NEW rows in the 'sos_alerts' table in real-time.
     */
    fun subscribeToSosAlerts(): Flow<SosAlert> {
        val channel = sosChannel ?: client.realtime.channel("sos_alerts_channel")
        sosChannel = channel
        
        return channel.postgresChangeFlow<PostgresAction.Insert>(schema = "public") {
            table = "sos_alerts"
        }.map { action ->
            android.util.Log.d("LiveLocationRepository", "RAW SIGNAL ARRIVED: ${action.record}")
            action.decodeRecord<SosAlert>()
        }
    }

    suspend fun connectRealtime() {
        if (client.realtime.status.value != io.github.jan.supabase.realtime.Realtime.Status.CONNECTED) {
            android.util.Log.d("LiveLocationRepository", "Connecting to Supabase Realtime...")
            try {
                client.realtime.connect()
                android.util.Log.d("LiveLocationRepository", "Realtime Connected Successfully")
            } catch (e: Exception) {
                android.util.Log.e("LiveLocationRepository", "Realtime Connection Failed: ${e.message}")
            }
        }
    }

    suspend fun subscribeChannel() {
        try {
            val channel = sosChannel ?: client.realtime.channel("sos_alerts_channel")
            sosChannel = channel
            channel.subscribe()
            android.util.Log.d("LiveLocationRepository", "Channel Subscribed Successfully")
        } catch (e: Exception) {
            android.util.Log.e("LiveLocationRepository", "REALTIME SUBSCRIPTION FAILED: ${e.message}", e)
        }
    }

    suspend fun getBroadcastChannel(groupId: Int): io.github.jan.supabase.realtime.RealtimeChannel {
        return client.realtime.channel("sos_broadcast_$groupId")
    }

    suspend fun deactivateSos(userId: Int): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                client.from("user_location").update(
                    kotlinx.serialization.json.buildJsonObject { put("is_sos", false) }
                ) { filter { eq("user_id", userId) } }

                client.from("sos_alerts").update(
                    kotlinx.serialization.json.buildJsonObject { put("status", "Resolved") }
                ) {
                    filter {
                        eq("user_id", userId)
                        eq("status", "Active")
                    }
                }

                Result.success(Unit)
            } catch (e: Exception) {
                android.util.Log.e("LiveLocationRepository", "SOS deactivation failed", e)
                Result.failure(e)
            }
        }
    }
}
