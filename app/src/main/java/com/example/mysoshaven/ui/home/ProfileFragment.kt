package com.example.mysoshaven.ui.home

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import coil.load
import coil.transform.CircleCropTransformation
import com.example.mysoshaven.R
import com.example.mysoshaven.service.LiveLocationService
import com.example.mysoshaven.ui.auth.MainActivity
import com.example.mysoshaven.utils.PrivacyManager
import com.example.mysoshaven.utils.SessionManager
import com.example.mysoshaven.viewmodel.AuthState
import com.example.mysoshaven.viewmodel.AuthViewModel
import com.example.mysoshaven.viewmodel.UploadState
import com.example.mysoshaven.viewmodel.ViewModelFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

class ProfileFragment : Fragment() {

    private lateinit var viewModel: AuthViewModel
    private var ivProfilePhoto: ImageView? = null
    private var tvProfileLetter: TextView? = null

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let { handleImageSelected(it) }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_profile, container, false)

        val factory = ViewModelFactory(requireContext())
        viewModel = ViewModelProvider(this, factory)[AuthViewModel::class.java]

        ivProfilePhoto = view.findViewById(R.id.ivProfilePhoto)
        tvProfileLetter = view.findViewById(R.id.tvProfileLetter)

        // Tap avatar to pick a new profile picture
        view.findViewById<View>(R.id.flProfileAvatar).setOnClickListener {
            pickImageLauncher.launch("image/*")
        }

        // Safety Settings
        view.findViewById<View>(R.id.rowEmergencyNotifications).setOnClickListener {
            startActivity(Intent(requireContext(), NotificationSettingsActivity::class.java))
        }

        view.findViewById<View>(R.id.rowAutoSos).setOnClickListener {
            val currentlyEnabled = PrivacyManager.isAutoSosEnabled(requireContext())
            val action = if (currentlyEnabled) "Disable" else "Enable"
            val message = if (currentlyEnabled)
                "Auto SOS Detection will stop monitoring for falls, crashes and abnormal heart rate."
            else
                "Auto SOS Detection will actively monitor for emergencies using sensors."
            AlertDialog.Builder(requireContext())
                .setTitle("$action Auto SOS Detection")
                .setMessage(message)
                .setPositiveButton(action) { _, _ ->
                    requireContext().getSharedPreferences("safety_prefs", Context.MODE_PRIVATE)
                        .edit().putBoolean("auto_sos", !currentlyEnabled).apply()
                    updateAutoSosUi(view)
                    val msg = if (!currentlyEnabled) "Auto SOS Detection enabled" else "Auto SOS Detection disabled"
                    Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        view.findViewById<View>(R.id.rowSensorDebug).setOnClickListener {
            startActivity(Intent(requireContext(), SensorDebugActivity::class.java))
        }

        // Account & Security
        view.findViewById<View>(R.id.btnChangePassword).setOnClickListener {
            startActivity(Intent(requireContext(), ChangePasswordActivity::class.java))
        }

        view.findViewById<View>(R.id.btnPrivacySettings).setOnClickListener {
            startActivity(Intent(requireContext(), PrivacySettingsActivity::class.java))
        }

        view.findViewById<View>(R.id.btnLogout).setOnClickListener {
            val sessionManager = SessionManager(requireContext())
            sessionManager.setLoginState(false)
            sessionManager.saveUserEmail("")
            sessionManager.saveUserId(-1)

            val serviceIntent = Intent(requireContext(), LiveLocationService::class.java)
            requireContext().stopService(serviceIntent)

            viewLifecycleOwner.lifecycleScope.launch {
                val intent = Intent(requireActivity(), MainActivity::class.java)
                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                startActivity(intent)
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.authState.collect { state ->
                when (state) {
                    is AuthState.Success -> {
                        val user = state.user
                        view.findViewById<TextView>(R.id.tvProfileFullName).text = user.fullName
                        view.findViewById<TextView>(R.id.tvProfileNameHero).text = user.fullName
                        view.findViewById<TextView>(R.id.tvProfileEmail).text = user.email
                        view.findViewById<TextView>(R.id.tvProfileEmailHero).text = user.email
                        view.findViewById<TextView>(R.id.tvProfilePhone).text = user.phoneNumber ?: "Not provided"
                        view.findViewById<TextView>(R.id.tvProfileDob).text = user.dateOfBirth
                        view.findViewById<TextView>(R.id.tvProfileGender).text = user.gender

                        val fullAddress = "${user.streetAddress}, ${user.postcode} ${user.city}, ${user.state}"
                        view.findViewById<TextView>(R.id.tvProfileAddress).text = fullAddress

                        val emergencyNameRel = "${user.emergencyContactName} (${user.emergencyRelationship})"
                        view.findViewById<TextView>(R.id.tvProfileEmergencyName).text = emergencyNameRel
                        view.findViewById<TextView>(R.id.tvProfileEmergencyPhone).text = user.emergencyPhone
                        view.findViewById<TextView>(R.id.tvProfileEmergencyEmail).text = user.emergencyEmail ?: "Not provided"

                        if (!user.profilePictureUrl.isNullOrEmpty()) {
                            showProfilePhoto(user.profilePictureUrl)
                        } else if (user.fullName.isNotEmpty()) {
                            tvProfileLetter?.text = user.fullName.first().toString().uppercase()
                            tvProfileLetter?.visibility = View.VISIBLE
                            ivProfilePhoto?.visibility = View.GONE
                        }
                    }
                    is AuthState.Error -> {
                        Toast.makeText(requireContext(), "Failed to load profile", Toast.LENGTH_SHORT).show()
                    }
                    else -> {}
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.uploadState.collect { state ->
                when (state) {
                    is UploadState.Loading -> {
                        Toast.makeText(requireContext(), "Uploading photo...", Toast.LENGTH_SHORT).show()
                    }
                    is UploadState.Success -> {
                        showProfilePhoto(state.url)
                        Toast.makeText(requireContext(), "Profile picture updated!", Toast.LENGTH_SHORT).show()
                    }
                    is UploadState.Error -> {
                        Toast.makeText(requireContext(), "Upload failed: ${state.message}", Toast.LENGTH_LONG).show()
                    }
                    else -> {}
                }
            }
        }

        viewModel.fetchCurrentUser()
        updateAutoSosUi(view)
        updateNotificationStatusUi(view)

        return view
    }

    override fun onResume() {
        super.onResume()
        view?.let {
            updateAutoSosUi(it)
            updateNotificationStatusUi(it)
        }
        // Re-fetch profile from DB so changes made elsewhere are always visible
        viewModel.fetchCurrentUser()
    }

    private fun showProfilePhoto(url: String) {
        ivProfilePhoto?.apply {
            visibility = View.VISIBLE
            load(url) {
                crossfade(true)
                transformations(CircleCropTransformation())
                placeholder(R.drawable.ic_nav_profile)
                error(R.drawable.ic_nav_profile)
            }
        }
        tvProfileLetter?.visibility = View.GONE
    }

    private fun handleImageSelected(uri: Uri) {
        val userId = viewModel.currentUser?.userId ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val bytes = withContext(Dispatchers.IO) { compressImage(uri) } ?: return@launch
            viewModel.uploadProfilePicture(userId, bytes, "jpg")
        }
    }

    private fun compressImage(uri: Uri): ByteArray? {
        return try {
            val cr = requireContext().contentResolver

            // First pass: read bounds only (no pixel allocation)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }

            // Choose a power-of-2 sample size so the decoded image is ≤ 1024px on each side
            var sampleSize = 1
            var w = bounds.outWidth
            var h = bounds.outHeight
            while (w > 1024 || h > 1024) { sampleSize *= 2; w /= 2; h /= 2 }

            // Second pass: decode pixels — always ARGB_8888 (software bitmap, Canvas-safe)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return null

            // Fine-scale down to max 512px
            val ratio = minOf(512f / decoded.width, 512f / decoded.height)
            val scaled = if (ratio < 1f) {
                Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * ratio).toInt(),
                    (decoded.height * ratio).toInt(),
                    true
                )
            } else decoded

            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
            out.toByteArray()
        } catch (e: Exception) {
            null
        }
    }

    private fun updateAutoSosUi(view: View) {
        val enabled = PrivacyManager.isAutoSosEnabled(requireContext())
        view.findViewById<TextView>(R.id.tvAutoSosStatus).text =
            if (enabled) "AI monitoring active" else "Monitoring paused"
        view.findViewById<View>(R.id.viewAutoSosDot).backgroundTintList =
            ContextCompat.getColorStateList(
                requireContext(),
                if (enabled) R.color.green_safe else R.color.textColorGrey
            )
    }

    private fun updateNotificationStatusUi(view: View) {
        val push = PrivacyManager.isPushNotificationEnabled(requireContext())
        val whatsapp = PrivacyManager.isWhatsAppAlertEnabled(requireContext())
        val sound = PrivacyManager.isSoundVibrationEnabled(requireContext())
        val parts = mutableListOf<String>()
        if (push) parts.add("Push")
        if (whatsapp) parts.add("WhatsApp")
        if (sound) parts.add("Sound")
        view.findViewById<TextView>(R.id.tvNotificationStatus).text =
            if (parts.isEmpty()) "All alerts disabled" else "${parts.joinToString(", ")} enabled"
    }
}
