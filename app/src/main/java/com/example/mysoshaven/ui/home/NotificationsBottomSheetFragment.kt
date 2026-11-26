package com.example.mysoshaven.ui.home

import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.mysoshaven.R
import com.google.android.material.bottomsheet.BottomSheetDialogFragment

data class AlertNotification(
    val id: String,
    val type: Type,
    val personName: String,
    val body: String,
    val timeText: String
) {
    enum class Type { SOS, LOW_BATTERY }
}

class NotificationsBottomSheetFragment : BottomSheetDialogFragment() {

    companion object {
        fun newInstance(items: List<AlertNotification>): NotificationsBottomSheetFragment {
            return NotificationsBottomSheetFragment().also { f ->
                f.pendingItems = items
            }
        }
    }

    private var pendingItems: List<AlertNotification> = emptyList()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.fragment_notifications_bottom_sheet, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val rv        = view.findViewById<RecyclerView>(R.id.rvNotifications)
        val empty     = view.findViewById<View>(R.id.layoutEmpty)
        val tvCount   = view.findViewById<TextView>(R.id.tvNotifCount)

        val adapter = NotifAdapter()
        rv.layoutManager = LinearLayoutManager(requireContext())
        rv.adapter = adapter

        adapter.submitList(pendingItems)

        if (pendingItems.isEmpty()) {
            rv.visibility   = View.GONE
            empty.visibility = View.VISIBLE
            tvCount.visibility = View.GONE
        } else {
            rv.visibility   = View.VISIBLE
            empty.visibility = View.GONE
            tvCount.text    = pendingItems.size.toString()
            tvCount.visibility = View.VISIBLE
        }
    }

    // ── Inline adapter ────────────────────────────────────────────────────────

    class NotifAdapter : ListAdapter<AlertNotification, NotifAdapter.VH>(DIFF) {

        class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
            val iconBg  : View      = itemView.findViewById(R.id.viewIconBg)
            val icon    : ImageView = itemView.findViewById(R.id.ivAlertIcon)
            val title   : TextView  = itemView.findViewById(R.id.tvAlertTitle)
            val body    : TextView  = itemView.findViewById(R.id.tvAlertBody)
            val time    : TextView  = itemView.findViewById(R.id.tvAlertTime)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_alert_notification, parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = getItem(position)
            holder.title.text = item.personName
            holder.body.text  = item.body
            holder.time.text  = item.timeText

            when (item.type) {
                AlertNotification.Type.SOS -> {
                    holder.iconBg.backgroundTintList =
                        android.content.res.ColorStateList.valueOf(Color.parseColor("#E53935"))
                    holder.icon.setImageResource(R.drawable.ic_sos_alert)
                    holder.icon.imageTintList =
                        android.content.res.ColorStateList.valueOf(Color.WHITE)
                }
                AlertNotification.Type.LOW_BATTERY -> {
                    holder.iconBg.backgroundTintList =
                        android.content.res.ColorStateList.valueOf(Color.parseColor("#F59E0B"))
                    holder.icon.setImageResource(R.drawable.ic_battery_full)
                    holder.icon.imageTintList =
                        android.content.res.ColorStateList.valueOf(Color.WHITE)
                }
            }
        }

        companion object {
            private val DIFF = object : DiffUtil.ItemCallback<AlertNotification>() {
                override fun areItemsTheSame(a: AlertNotification, b: AlertNotification) = a.id == b.id
                override fun areContentsTheSame(a: AlertNotification, b: AlertNotification) = a == b
            }
        }
    }
}
