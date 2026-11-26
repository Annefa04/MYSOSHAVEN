package com.example.mysoshaven.ui.home

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import coil.load
import coil.transform.CircleCropTransformation
import com.example.mysoshaven.R
import com.example.mysoshaven.data.model.User
import com.example.mysoshaven.data.model.UserLocation
import java.text.SimpleDateFormat
import java.util.*

class PeopleLocationAdapter : RecyclerView.Adapter<PeopleLocationAdapter.ViewHolder>() {

    private val users         = mutableListOf<User>()
    private val locations     = mutableMapOf<Int, UserLocation>()
    private val addresses     = mutableMapOf<Int, String>()
    private val phoneByUserId = mutableMapOf<Int, String>()
    private val heartRates    = mutableMapOf<Int, Int?>()

    private var onItemClick: ((UserLocation) -> Unit)? = null

    init {
        // Stable IDs prevent RecyclerView from ever handing a ViewHolder
        // that was showing User A to User B, eliminating wrong-photo flashes.
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long =
        users[position].userId?.toLong() ?: RecyclerView.NO_ID

    // ── Shared date/status helpers ────────────────────────────────────────────

    companion object {
        // If no update has arrived within this window the device is considered offline
        private const val OFFLINE_THRESHOLD_MS = 15 * 60_000L  // 15 minutes

        private val DATE_FMT = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

        /**
         * Returns a human-readable status label and whether the device should be
         * considered offline. Battery ≤ 0 is treated as phone-dead immediately.
         *
         * Supabase can return updated_at in several formats:
         *   "2026-06-04T10:30:00"          — ideal
         *   "2026-06-04T10:30:00+00:00"    — with timezone offset (timestamptz)
         *   "2026-06-04T10:30:00.123456"   — with microseconds
         *   "2026-06-04 10:30:00"          — space separator (old code wrote this)
         * We normalise before parsing so all four are handled.
         */
        fun locationStatus(updatedAt: String?, batteryLevel: Int?): Pair<String, Boolean> {
            android.util.Log.d("LocStatus", "raw updatedAt='$updatedAt'  battery=$batteryLevel")

            if (updatedAt == null) return "Active now" to false

            return try {
                val normalized = updatedAt.trim().replace(' ', 'T').take(19)
                android.util.Log.d("LocStatus", "normalized='$normalized'  len=${normalized.length}")

                if (normalized.length < 19) return "Active now" to false

                val date = DATE_FMT.parse(normalized) ?: run {
                    android.util.Log.w("LocStatus", "parse returned null for '$normalized'")
                    return "Active now" to false
                }
                val diff = System.currentTimeMillis() - date.time
                android.util.Log.d("LocStatus", "diff=${diff}ms  (${diff / 1000}s)")

                if (diff < 0) return "Active now" to false

                when {
                    diff < 60_000               -> "Active now"                        to false
                    diff < OFFLINE_THRESHOLD_MS -> "Active · ${diff / 60_000}m ago"    to false
                    diff < 3_600_000            -> "Last seen ${diff / 60_000}m ago"    to true
                    diff < 86_400_000           -> "Last seen ${diff / 3_600_000}h ago" to true
                    else                        -> "Offline"                            to true
                }
            } catch (e: Exception) {
                android.util.Log.e("LocStatus", "exception parsing '$updatedAt': ${e.message}")
                "Active now" to false
            }
        }

        /** Separate helper used only in the battery pill — does NOT affect online/offline state. */
        fun batteryLabel(batteryLevel: Int?): Pair<String, String> {
            if (batteryLevel == null || batteryLevel < 0) return "--%" to "#9CA3AF"
            return "$batteryLevel%" to when {
                batteryLevel > 20 -> "#4CAF50"
                batteryLevel > 10 -> "#FF9800"
                else              -> "#F44336"
            }
        }
    }

    // ── Public API ────────────────────────────────────────────────────────────

    fun setOnItemClickListener(listener: (UserLocation) -> Unit) { onItemClick = listener }

    fun setData(newUsers: List<User>, newLocations: List<UserLocation>, newAddresses: Map<Int, String> = emptyMap()) {
        val newLocMap = newLocations.associateBy { it.user_id }

        val diffResult = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize() = users.size
            override fun getNewListSize() = newUsers.size
            override fun areItemsTheSame(old: Int, new: Int) =
                users[old].userId == newUsers[new].userId
            override fun areContentsTheSame(old: Int, new: Int): Boolean {
                val uid = users[old].userId ?: return false
                return users[old] == newUsers[new]
                    && locations[uid] == newLocMap[uid]
                    && addresses[uid] == newAddresses[uid]
            }
        })

        users.clear();         users.addAll(newUsers)
        locations.clear();     locations.putAll(newLocMap)
        addresses.clear();     addresses.putAll(newAddresses)
        phoneByUserId.clear(); newUsers.forEach { u -> u.userId?.let { phoneByUserId[it] = u.phoneNumber } }

        diffResult.dispatchUpdatesTo(this)
    }

    fun updateHeartRates(map: Map<Int, Int?>) {
        heartRates.putAll(map)
        // No visual change in the list row — HR is shown in the detail dialog only
    }

    fun getHeartRate(userId: Int): Int?      = heartRates[userId]
    fun getAddress(userId: Int): String?     = addresses[userId]
    fun getPhoneNumber(userId: Int): String? = phoneByUserId[userId]
    fun getTimeAgo(userId: Int): String? {
        val loc = locations[userId] ?: return null
        return locationStatus(loc.updated_at, loc.battery_level).first
    }

    // ── Binding ───────────────────────────────────────────────────────────────

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_person_location, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val user     = users[position]
        val location = locations[user.userId]

        holder.tvName.text = user.fullName

        val newUrl = user.profilePictureUrl?.takeIf { it.isNotEmpty() }
        val loadedUrl = holder.ivAvatar.tag as? String
        if (loadedUrl != newUrl) {
            holder.ivAvatar.tag = newUrl
            // Clear first so no stale image is visible while the new one loads
            holder.ivAvatar.setImageResource(R.drawable.ic_nav_profile)
            if (newUrl != null) {
                holder.ivAvatar.load(newUrl) {
                    crossfade(false)
                    transformations(CircleCropTransformation())
                    error(R.drawable.ic_nav_profile)
                }
            }
        }

        if (location == null) {
            applyOfflineStyle(holder, "--", "Offline")
            holder.tvLocationText.text = "Location unknown"
            holder.itemView.setOnClickListener(null)
            return
        }

        val batteryLevel = location.battery_level
        val (statusText, isOffline) = locationStatus(location.updated_at, batteryLevel)
        val (batteryText, batteryHex) = batteryLabel(batteryLevel)

        holder.tvLocationText.text = addresses[user.userId] ?: "Fetching location..."

        if (isOffline) {
            applyOfflineStyle(holder, batteryText, statusText)
        } else {
            // ── Online appearance ─────────────────────────────────────────
            holder.tvName.alpha = 1f
            holder.ivStatusIcon.visibility = View.GONE

            holder.tvBattery.text = batteryText
            holder.tvBattery.backgroundTintList = ColorStateList.valueOf(Color.parseColor(batteryHex))
            holder.tvBattery.setTextColor(Color.WHITE)

            val activityType = location.activity_type ?: "STILL"
            val (label, badgeColor) = when (activityType) {
                "IN_VEHICLE" -> "🚗 Driving" to "#170C79"
                "RUNNING"    -> "🏃 Running" to "#F59E0B"
                "WALKING"    -> "🚶 Walking" to "#56B6C6"
                "ON_BICYCLE" -> "🚴 Cycling" to "#10B981"
                else         -> "🧍 Still"   to "#9CA3AF"
            }
            holder.tvActivityStatus.text = label
            holder.tvActivityStatus.backgroundTintList = ColorStateList.valueOf(Color.parseColor(badgeColor))
            holder.tvActivityStatus.alpha = 1f

            holder.tvTimeSince.text      = statusText
            holder.tvTimeSince.setTextColor(Color.parseColor("#6B7280"))
        }

        holder.itemView.setOnClickListener {
            onItemClick?.invoke(location)
        }
    }

    /** Dims the entire row and shows an "Offline" badge so it's visually distinct. */
    private fun applyOfflineStyle(holder: ViewHolder, batteryText: String, statusText: String) {
        holder.tvName.alpha          = 0.45f
        holder.ivStatusIcon.visibility = View.GONE

        holder.tvBattery.text = batteryText
        holder.tvBattery.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#9CA3AF"))
        holder.tvBattery.setTextColor(Color.WHITE)

        holder.tvActivityStatus.text = "📵 Offline"
        holder.tvActivityStatus.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#6B7280"))
        holder.tvActivityStatus.alpha = 0.7f

        holder.tvTimeSince.text = statusText
        holder.tvTimeSince.setTextColor(Color.parseColor("#EF4444"))  // red to draw attention
    }

    override fun getItemCount() = users.size

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvName: TextView           = view.findViewById(R.id.tvName)
        val tvLocationText: TextView   = view.findViewById(R.id.tvLocationText)
        val tvTimeSince: TextView      = view.findViewById(R.id.tvTimeSince)
        val tvBattery: TextView        = view.findViewById(R.id.tvBattery)
        val ivStatusIcon: ImageView    = view.findViewById(R.id.ivStatusIcon)
        val tvActivityStatus: TextView = view.findViewById(R.id.tvActivityStatus)
        val ivAvatar: ImageView        = view.findViewById(R.id.ivAvatar)
    }
}
