package com.example.mysoshaven.ui.home

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.mysoshaven.R
import com.example.mysoshaven.data.model.User
import com.example.mysoshaven.repository.LiveLocationRepository
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.launch

class CircleMembersBottomSheetFragment : BottomSheetDialogFragment() {

    private val groupId: Int get() = arguments?.getInt(ARG_GROUP_ID) ?: 0
    private val groupName: String get() = arguments?.getString(ARG_GROUP_NAME) ?: ""

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.bottom_sheet_circle_members, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        view.findViewById<TextView>(R.id.tvSheetGroupName).text = groupName
        view.findViewById<ImageView>(R.id.btnSheetClose).setOnClickListener { dismiss() }

        val tvCount = view.findViewById<TextView>(R.id.tvSheetMemberCount)
        val progress = view.findViewById<ProgressBar>(R.id.progressBar)
        val tvEmpty = view.findViewById<TextView>(R.id.tvEmpty)
        val rv = view.findViewById<RecyclerView>(R.id.rvMembers)
        rv.layoutManager = LinearLayoutManager(requireContext())

        progress.visibility = View.VISIBLE

        viewLifecycleOwner.lifecycleScope.launch {
            val result = LiveLocationRepository().getGroupMembers(groupId)
            progress.visibility = View.GONE

            val members = result.getOrNull() ?: emptyList()
            if (members.isEmpty()) {
                tvEmpty.visibility = View.VISIBLE
                return@launch
            }

            tvCount.text = "${members.size} member${if (members.size == 1) "" else "s"}"
            rv.adapter = CircleMembersAdapter(members) { phone ->
                startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")))
            }
        }
    }

    companion object {
        const val TAG = "CircleMembersSheet"
        private const val ARG_GROUP_ID = "group_id"
        private const val ARG_GROUP_NAME = "group_name"

        fun newInstance(groupId: Int, groupName: String) =
            CircleMembersBottomSheetFragment().apply {
                arguments = Bundle().apply {
                    putInt(ARG_GROUP_ID, groupId)
                    putString(ARG_GROUP_NAME, groupName)
                }
            }
    }
}

class CircleMembersAdapter(
    private val members: List<User>,
    private val onCall: (String) -> Unit
) : RecyclerView.Adapter<CircleMembersAdapter.ViewHolder>() {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvInitial: TextView = view.findViewById(R.id.tvMemberInitial)
        val tvName: TextView = view.findViewById(R.id.tvMemberName)
        val tvPhone: TextView = view.findViewById(R.id.tvMemberPhone)
        val btnCall: View = view.findViewById(R.id.btnCallMember)
        val tvEmergencyName: TextView = view.findViewById(R.id.tvEmergencyName)
        val tvEmergencyRelationship: TextView = view.findViewById(R.id.tvEmergencyRelationship)
        val tvEmergencyPhone: TextView = view.findViewById(R.id.tvEmergencyPhone)
        val btnCallEmergency: View = view.findViewById(R.id.btnCallEmergency)
        val rowEmergencyEmail: View = view.findViewById(R.id.rowEmergencyEmail)
        val tvEmergencyEmail: TextView = view.findViewById(R.id.tvEmergencyEmail)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_circle_member, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val user = members[position]

        holder.tvInitial.text = user.fullName.firstOrNull()?.uppercase() ?: "?"
        holder.tvName.text = user.fullName
        holder.tvPhone.text = user.phoneNumber
        holder.btnCall.setOnClickListener { onCall(user.phoneNumber) }

        holder.tvEmergencyName.text = user.emergencyContactName
        holder.tvEmergencyRelationship.text = user.emergencyRelationship
        holder.tvEmergencyPhone.text = user.emergencyPhone
        holder.btnCallEmergency.setOnClickListener { onCall(user.emergencyPhone) }

        val email = user.emergencyEmail
        if (!email.isNullOrBlank()) {
            holder.rowEmergencyEmail.visibility = View.VISIBLE
            holder.tvEmergencyEmail.text = email
        } else {
            holder.rowEmergencyEmail.visibility = View.GONE
        }
    }

    override fun getItemCount() = members.size
}
