package com.example.mysoshaven.ui.home

import android.app.Dialog
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.mysoshaven.AppConfig
import com.example.mysoshaven.R
import com.example.mysoshaven.repository.GroupRepository
import com.example.mysoshaven.repository.LiveLocationRepository
import com.example.mysoshaven.utils.SessionManager
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch

class CirclesFragment : Fragment() {

    private lateinit var rvCircles: RecyclerView
    private lateinit var emptyState: LinearLayout
    private lateinit var adapter: CirclesAdapter
    private lateinit var repository: LiveLocationRepository
    private lateinit var groupRepository: GroupRepository
    private lateinit var sessionManager: SessionManager

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_circles, container, false)

        rvCircles = view.findViewById(R.id.rvCircles)
        emptyState = view.findViewById(R.id.emptyState)

        repository = LiveLocationRepository()
        groupRepository = GroupRepository()
        sessionManager = SessionManager(requireContext())

        setupRecyclerView()
        loadCircles()

        val launchCreate = View.OnClickListener {
            CreateGroupDialogFragment().apply {
                onGroupCreated = { loadCircles() }
            }.show(parentFragmentManager, CreateGroupDialogFragment.TAG)
        }
        view.findViewById<View>(R.id.btnNewCircle).setOnClickListener(launchCreate)
        view.findViewById<View>(R.id.btnEmptyCreate).setOnClickListener(launchCreate)

        view.findViewById<View>(R.id.btnJoinWithCode).setOnClickListener {
            showJoinByCodeDialog()
        }

        return view
    }

    override fun onResume() {
        super.onResume()
        loadCircles()
    }

    private fun setupRecyclerView() {
        adapter = CirclesAdapter(
            groups = emptyList(),
            onCircleClick = { group ->
                CircleMembersBottomSheetFragment
                    .newInstance(group.groupId ?: 0, group.groupName)
                    .show(parentFragmentManager, CircleMembersBottomSheetFragment.TAG)
            },
            onShareInvite = { group ->
                val token = group.inviteToken
                if (token == null) {
                    Toast.makeText(requireContext(), "No invite code for this circle — delete and recreate it to get one", Toast.LENGTH_LONG).show()
                } else {
                    val link = AppConfig.inviteLink(token)
                    val shareText = buildString {
                        append("You're invited to join my safety circle ")
                        append("\"${group.groupName}\" on MySOS Haven! 🛡️\n\n")
                        append("🔗 Tap to join:\n")
                        append("$link\n\n")
                        append("🔑 Or enter this code manually:\n")
                        append("$token\n\n")
                        append("To join manually: Open MySOS Haven → Circles → Join Code → enter code above")
                    }
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, shareText)
                        putExtra(Intent.EXTRA_SUBJECT, "Join my MySOS Haven safety circle")
                    }
                    startActivity(Intent.createChooser(intent, "Share invite via"))
                }
            })
        rvCircles.layoutManager = LinearLayoutManager(requireContext())
        rvCircles.adapter = adapter
    }

    private fun showJoinByCodeDialog() {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_join_code, null)
        val etCode = dialogView.findViewById<EditText>(R.id.etInviteCode)

        val dialog = Dialog(requireContext(), android.R.style.Theme_Material_Light_Dialog_NoActionBar)
        dialog.setContentView(dialogView)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout(
                (resources.displayMetrics.widthPixels * 0.90).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        dialogView.findViewById<View>(R.id.btnCancel).setOnClickListener {
            dialog.dismiss()
        }

        dialogView.findViewById<View>(R.id.btnJoin).setOnClickListener {
            val code = etCode.text.toString().trim()
            if (code.isEmpty()) {
                etCode.error = "Please enter an invite code"
                return@setOnClickListener
            }
            dialog.dismiss()
            val intent = Intent(requireContext(), JoinGroupActivity::class.java)
            intent.putExtra("invite_token", code)
            startActivity(intent)
        }

        dialog.show()
    }

    private fun loadCircles() {
        val userId = sessionManager.getUserId()
        if (userId == -1) return

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = repository.getUserGroups(userId)
                val groups = result.getOrNull() ?: emptyList()

                if (groups.isEmpty()) {
                    emptyState.visibility = View.VISIBLE
                    rvCircles.visibility = View.GONE
                } else {
                    val memberCounts = groups
                        .map { group -> async { (group.groupId ?: 0) to groupRepository.getMemberCount(group.groupId ?: 0) } }
                        .awaitAll()
                        .toMap()

                    emptyState.visibility = View.GONE
                    rvCircles.visibility = View.VISIBLE
                    adapter.updateGroups(groups, memberCounts)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }
}
