package com.example.mysoshaven.ui.home

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.mysoshaven.R
import com.example.mysoshaven.data.model.SavedPlace

class SavedPlaceAdapter(
    private val onDelete: (SavedPlace) -> Unit
) : RecyclerView.Adapter<SavedPlaceAdapter.ViewHolder>() {

    private val items = mutableListOf<SavedPlace>()

    fun setData(data: List<SavedPlace>) {
        items.clear()
        items.addAll(data)
        notifyDataSetChanged()
    }

    inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvIcon: TextView = view.findViewById(R.id.tvPlaceIcon)
        val tvName: TextView = view.findViewById(R.id.tvPlaceName)
        val tvAddress: TextView = view.findViewById(R.id.tvPlaceAddress)
        val tvRadius: TextView = view.findViewById(R.id.tvPlaceRadius)
        val btnDelete: ImageButton = view.findViewById(R.id.btnDeletePlace)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_saved_place, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val place = items[position]
        holder.tvIcon.text = placeIcon(place.name)
        holder.tvName.text = place.name
        holder.tvAddress.text = place.address ?: "No address saved"
        holder.tvRadius.text = "Notify within ${place.radiusMeters}m"
        holder.btnDelete.setOnClickListener { onDelete(place) }
    }

    override fun getItemCount() = items.size

    private fun placeIcon(name: String): String {
        val lower = name.lowercase()
        return when {
            lower.contains("home") || lower.contains("rumah") -> "🏠"
            lower.contains("school") || lower.contains("sekolah") || lower.contains("college") || lower.contains("university") -> "🏫"
            lower.contains("work") || lower.contains("office") || lower.contains("pejabat") -> "🏢"
            lower.contains("hospital") || lower.contains("clinic") -> "🏥"
            lower.contains("gym") || lower.contains("sport") -> "🏋️"
            lower.contains("mosque") || lower.contains("masjid") || lower.contains("church") -> "🕌"
            else -> "📍"
        }
    }
}
