package com.example.mysoshaven.ui.home

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.mysoshaven.R
import com.example.mysoshaven.data.model.SafeZone

class SafeZoneAdapter(
    private val onNavigateClick: (SafeZone) -> Unit
) : RecyclerView.Adapter<SafeZoneAdapter.SafeZoneViewHolder>() {

    private val safeZones = mutableListOf<SafeZone>()

    fun submitList(newSafeZones: List<SafeZone>) {
        safeZones.clear()
        safeZones.addAll(newSafeZones)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SafeZoneViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_safe_zone, parent, false)
        return SafeZoneViewHolder(view)
    }

    override fun onBindViewHolder(holder: SafeZoneViewHolder, position: Int) {
        holder.bind(safeZones[position])
    }

    override fun getItemCount(): Int = safeZones.size

    inner class SafeZoneViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvName: TextView = itemView.findViewById(R.id.tvSafeZoneName)
        private val tvAddress: TextView = itemView.findViewById(R.id.tvSafeZoneAddress)
        private val tvDistance: TextView = itemView.findViewById(R.id.tvSafeZoneDistance)
        private val vColorIndicator: View = itemView.findViewById(R.id.vColorIndicator)
        private val btnNavigate: LinearLayout = itemView.findViewById(R.id.btnNavigate)

        fun bind(safeZone: SafeZone) {
            tvName.text = safeZone.name
            
            val addr = safeZone.address.takeIf { it.isNotBlank() } ?: safeZone.type.displayName
            tvAddress.text = addr

            // Format distance
            val distanceStr = if (safeZone.distanceMeters >= 1000) {
                String.format("%.1f km away", safeZone.distanceMeters / 1000.0)
            } else {
                "${safeZone.distanceMeters.toInt()} m away"
            }
            tvDistance.text = distanceStr

            // Set color indicator based on type
            val background = vColorIndicator.background as? GradientDrawable
            if (background != null) {
                background.setColor(Color.parseColor(safeZone.type.colorHex))
            } else {
                val newBg = GradientDrawable()
                newBg.shape = GradientDrawable.OVAL
                newBg.setColor(Color.parseColor(safeZone.type.colorHex))
                vColorIndicator.background = newBg
            }

            btnNavigate.setOnClickListener {
                onNavigateClick(safeZone)
            }
        }
    }
}
