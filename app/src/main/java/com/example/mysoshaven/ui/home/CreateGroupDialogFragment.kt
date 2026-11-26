package com.example.mysoshaven.ui.home

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.example.mysoshaven.AppConfig
import com.example.mysoshaven.R
import com.example.mysoshaven.repository.GroupRepository
import com.example.mysoshaven.utils.SessionManager
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.launch

class CreateGroupDialogFragment : BottomSheetDialogFragment() {

    private val repository = GroupRepository()
    private var inviteToken = ""
    private var createdGroupName = ""

    var onGroupCreated: (() -> Unit)? = null

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.dialog_create_group, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val sessionManager = SessionManager(requireContext())

        val layoutForm    = view.findViewById<LinearLayout>(R.id.layoutForm)
        val layoutSuccess = view.findViewById<LinearLayout>(R.id.layoutSuccess)
        val etName        = view.findViewById<EditText>(R.id.etGroupName)
        val etDesc        = view.findViewById<EditText>(R.id.etGroupDescription)
        val btnCancel     = view.findViewById<MaterialButton>(R.id.btnCancel)
        val btnCreate     = view.findViewById<MaterialButton>(R.id.btnCreate)
        val tvCode        = view.findViewById<TextView>(R.id.tvInviteCode)
        val tvSuccessMsg  = view.findViewById<TextView>(R.id.tvGroupNameSuccess)
        val btnDone       = view.findViewById<MaterialButton>(R.id.btnDone)
        val btnShare      = view.findViewById<MaterialButton>(R.id.btnShare)

        btnCancel.setOnClickListener { dismiss() }

        btnCreate.setOnClickListener {
            val name = etName.text.toString().trim()
            if (name.isEmpty()) {
                etName.error = "Please enter a circle name"
                return@setOnClickListener
            }
            val userId = sessionManager.getUserId()
            if (userId == -1) return@setOnClickListener

            btnCreate.isEnabled = false
            btnCreate.text = "Creating…"

            viewLifecycleOwner.lifecycleScope.launch {
                val result = repository.createGroup(name, userId)
                result.fold(
                    onSuccess = { group ->
                        inviteToken = group.inviteToken ?: ""
                        createdGroupName = group.groupName
                        tvSuccessMsg.text = "\"${group.groupName}\" is ready to share"
                        tvCode.text = inviteToken
                        layoutForm.visibility = View.GONE
                        layoutSuccess.visibility = View.VISIBLE
                        onGroupCreated?.invoke()
                    },
                    onFailure = { e ->
                        btnCreate.isEnabled = true
                        btnCreate.text = "Create"
                        Toast.makeText(requireContext(), "Failed: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                )
            }
        }

        btnDone.setOnClickListener { dismiss() }

        btnShare.setOnClickListener {
            if (inviteToken.isEmpty()) return@setOnClickListener
            val link = AppConfig.inviteLink(inviteToken)
            val text = buildString {
                append("Join my safety circle \"$createdGroupName\" on MySOS Haven! 🛡️\n\n")
                append("🔗 Tap to join:\n$link\n\n")
                append("🔑 Or enter code:\n$inviteToken")
            }
            startActivity(Intent.createChooser(
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                },
                "Share invite via"
            ))
        }
    }

    companion object {
        const val TAG = "CreateGroupDialog"
    }
}
