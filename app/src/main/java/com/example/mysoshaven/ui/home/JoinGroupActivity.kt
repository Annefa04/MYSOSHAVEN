package com.example.mysoshaven.ui.home

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.mysoshaven.R
import com.example.mysoshaven.repository.GroupRepository
import com.example.mysoshaven.ui.auth.MainActivity
import com.example.mysoshaven.utils.SessionManager
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

class JoinGroupActivity : AppCompatActivity() {

    private lateinit var repository: GroupRepository
    private lateinit var sessionManager: SessionManager

    private lateinit var layoutCodeEntry: LinearLayout
    private lateinit var layoutLoading: LinearLayout
    private lateinit var layoutGroupInfo: ScrollView
    private lateinit var layoutError: LinearLayout

    private lateinit var etInviteCode: EditText
    private lateinit var btnFindCircle: FrameLayout
    private lateinit var tvFindLabel: TextView
    private lateinit var progressFind: ProgressBar

    private lateinit var tvJoinGroupName: TextView
    private lateinit var tvMemberCount: TextView
    private lateinit var tvCreatorName: TextView
    private lateinit var tvAlreadyMember: LinearLayout
    private lateinit var btnJoinGroup: FrameLayout
    private lateinit var tvJoinLabel: TextView
    private lateinit var progressJoin: ProgressBar
    private lateinit var btnErrorDismiss: FrameLayout

    private lateinit var btnClose: ImageButton
    private lateinit var tabCreate: LinearLayout

    private var groupId = -1
    private var alreadyMember = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_join_group)

        repository = GroupRepository()
        sessionManager = SessionManager(this)

        layoutCodeEntry = findViewById(R.id.layoutCodeEntry)
        layoutLoading = findViewById(R.id.layoutLoading)
        layoutGroupInfo = findViewById(R.id.layoutGroupInfo)
        layoutError = findViewById(R.id.layoutError)

        etInviteCode = findViewById(R.id.etInviteCode)
        btnFindCircle = findViewById(R.id.btnFindCircle)
        tvFindLabel = findViewById(R.id.tvFindLabel)
        progressFind = findViewById(R.id.progressFind)

        tvJoinGroupName = findViewById(R.id.tvJoinGroupName)
        tvMemberCount = findViewById(R.id.tvMemberCount)
        tvCreatorName = findViewById(R.id.tvCreatorName)
        tvAlreadyMember = findViewById(R.id.tvAlreadyMember)
        btnJoinGroup = findViewById(R.id.btnJoinGroup)
        tvJoinLabel = findViewById(R.id.tvJoinLabel)
        progressJoin = findViewById(R.id.progressJoin)
        btnErrorDismiss = findViewById(R.id.btnErrorDismiss)

        btnClose = findViewById(R.id.btnClose)
        tabCreate = findViewById(R.id.tabCreate)

        btnClose.setOnClickListener { finish() }
        tabCreate.setOnClickListener {
            CreateGroupDialogFragment().apply {
                onGroupCreated = { finish() }
            }.show(supportFragmentManager, CreateGroupDialogFragment.TAG)
        }

        btnJoinGroup.setOnClickListener {
            if (alreadyMember) { navigateHome(); return@setOnClickListener }
            joinGroup()
        }

        btnFindCircle.setOnClickListener {
            val code = etInviteCode.text.toString().trim()
            if (code.isEmpty()) {
                Toast.makeText(this, "Please enter an invite code", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            loadGroupByToken(code, sessionManager.getUserId())
        }

        btnErrorDismiss.setOnClickListener {
            showCodeEntry()
        }

        val userId = sessionManager.getUserId()
        if (userId == -1) {
            Toast.makeText(this, "Please log in first to join a circle", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }

        val token = intent?.data?.getQueryParameter("token")
            ?: intent?.getStringExtra("invite_token")

        if (token.isNullOrBlank()) {
            showCodeEntry()
        } else {
            loadGroupByToken(token, userId)
        }
    }

    private fun loadGroupByToken(token: String, userId: Int) {
        layoutCodeEntry.visibility = View.GONE
        layoutLoading.visibility = View.VISIBLE
        layoutGroupInfo.visibility = View.GONE
        layoutError.visibility = View.GONE

        lifecycleScope.launch {
            try {
                val group = repository.getGroupByToken(token).getOrNull()
                if (group == null || group.groupId == null) { showError(); return@launch }

                groupId = group.groupId

                val (count, creator, isMember) = coroutineScope {
                    val countJob = async { repository.getMemberCount(groupId) }
                    val creatorJob = async { group.createdBy?.let { repository.getGroupCreator(it) } }
                    val memberJob = async { repository.isAlreadyMember(groupId, userId) }
                    Triple(countJob.await(), creatorJob.await(), memberJob.await())
                }

                tvJoinGroupName.text = group.groupName
                tvMemberCount.text = count.toString()
                tvCreatorName.text = creator?.fullName ?: "Unknown"
                alreadyMember = isMember

                if (isMember) {
                    tvAlreadyMember.visibility = View.VISIBLE
                    tvJoinLabel.text = "Go to Home"
                }

                layoutLoading.visibility = View.GONE
                layoutGroupInfo.visibility = View.VISIBLE
            } catch (e: Exception) {
                showError()
            }
        }
    }

    private fun joinGroup() {
        val userId = sessionManager.getUserId()
        if (userId == -1 || groupId == -1) return

        setJoinLoading(true)
        lifecycleScope.launch {
            val result = repository.joinGroup(groupId, userId)
            setJoinLoading(false)
            result.fold(
                onSuccess = {
                    Toast.makeText(this@JoinGroupActivity, "You've joined the circle! 🎉", Toast.LENGTH_SHORT).show()
                    navigateHome()
                },
                onFailure = { e ->
                    Toast.makeText(this@JoinGroupActivity, "Failed to join: ${e.message}", Toast.LENGTH_LONG).show()
                }
            )
        }
    }

    private fun setJoinLoading(loading: Boolean) {
        btnJoinGroup.isEnabled = !loading
        tvJoinLabel.visibility = if (loading) View.GONE else View.VISIBLE
        progressJoin.visibility = if (loading) View.VISIBLE else View.GONE
    }

    private fun navigateHome() {
        val intent = Intent(this, HomeActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        startActivity(intent)
        finish()
    }

    private fun showCodeEntry() {
        layoutCodeEntry.visibility = View.VISIBLE
        layoutLoading.visibility = View.GONE
        layoutGroupInfo.visibility = View.GONE
        layoutError.visibility = View.GONE
        groupId = -1
        alreadyMember = false
    }

    private fun showError() {
        layoutCodeEntry.visibility = View.GONE
        layoutLoading.visibility = View.GONE
        layoutGroupInfo.visibility = View.GONE
        layoutError.visibility = View.VISIBLE
    }
}
