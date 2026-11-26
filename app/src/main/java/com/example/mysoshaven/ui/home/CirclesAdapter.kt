package com.example.mysoshaven.ui.home

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.example.mysoshaven.R
import com.example.mysoshaven.data.model.Group

class CirclesAdapter(
    private var groups: List<Group>,
    private var memberCounts: Map<Int, Int> = emptyMap(),
    private val onShareInvite: (Group) -> Unit,
    private val onCircleClick: (Group) -> Unit = {}
) : RecyclerView.Adapter<CirclesAdapter.ViewHolder>() {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val headerBackground: View     = view.findViewById(R.id.headerBackground)
        val tvGroupEmojis: TextView    = view.findViewById(R.id.tvGroupEmojis)
        val tvCircleName: TextView     = view.findViewById(R.id.tvCircleName)
        val tvCircleDesc: TextView     = view.findViewById(R.id.tvCircleDesc)
        val tvMemberCount: TextView    = view.findViewById(R.id.tvMemberCount)
        val btnShareInvite: ImageButton = view.findViewById(R.id.btnShareInvite)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_circle, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val group = groups[position]
        holder.tvCircleName.text = group.groupName

        val (color, emoji, desc) = when {
            group.groupName.contains("Family", ignoreCase = true)  -> Triple("#A855F7", "👨‍👩‍👧‍👦", "Close family members")
            group.groupName.contains("Friends", ignoreCase = true) -> Triple("#3B82F6", "👯‍♂️", "Closest friends")
            group.groupName.contains("Work", ignoreCase = true)    -> Triple("#10B981", "💼", "Work colleagues")
            else -> {
                val colors = listOf("#170C79", "#56B6C6", "#D25353", "#F59E0B")
                val emojis = listOf("🛡️", "📍", "🤝", "🏠")
                Triple(colors[position % colors.size], emojis[position % emojis.size], "Shared safety circle")
            }
        }

        val avatarDrawable = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(color))
        }
        holder.headerBackground.background = avatarDrawable
        holder.tvGroupEmojis.text = emoji
        holder.tvCircleDesc.text = desc
        val count = memberCounts[group.groupId] ?: 0
        holder.tvMemberCount.text = "$count member${if (count == 1) "" else "s"}"

        holder.btnShareInvite.setOnClickListener { onShareInvite(group) }
        holder.itemView.setOnClickListener { onCircleClick(group) }
    }

    override fun getItemCount() = groups.size

    fun updateGroups(newGroups: List<Group>, newMemberCounts: Map<Int, Int> = emptyMap()) {
        val diffResult = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize() = groups.size
            override fun getNewListSize() = newGroups.size
            override fun areItemsTheSame(old: Int, new: Int) =
                groups[old].groupId == newGroups[new].groupId
            override fun areContentsTheSame(old: Int, new: Int) =
                groups[old] == newGroups[new] && memberCounts[groups[old].groupId] == newMemberCounts[newGroups[new].groupId]
        })
        groups = newGroups
        memberCounts = newMemberCounts
        diffResult.dispatchUpdatesTo(this)
    }
}
