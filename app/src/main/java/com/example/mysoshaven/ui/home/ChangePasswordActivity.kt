package com.example.mysoshaven.ui.home

import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import android.widget.ViewFlipper
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.example.mysoshaven.R
import com.example.mysoshaven.utils.SessionManager
import com.example.mysoshaven.viewmodel.AuthState
import com.example.mysoshaven.viewmodel.AuthViewModel
import com.example.mysoshaven.viewmodel.ViewModelFactory
import kotlinx.coroutines.launch

class ChangePasswordActivity : AppCompatActivity() {

    private lateinit var viewFlipper: ViewFlipper
    private lateinit var viewModel: AuthViewModel
    private lateinit var userEmail: String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_change_password)

        viewFlipper = findViewById(R.id.viewFlipper)
        viewModel = ViewModelProvider(this, ViewModelFactory(this))[AuthViewModel::class.java]

        userEmail = SessionManager(this).getUserEmail() ?: ""

        findViewById<android.view.View>(R.id.btnBack).setOnClickListener { finish() }

        // Step 2: verify OTP
        val etOtp = findViewById<EditText>(R.id.etOtp)
        findViewById<FrameLayout>(R.id.btnVerifyOtp).setOnClickListener {
            val otp = etOtp.text.toString().trim()
            if (otp.length != 6) {
                Toast.makeText(this, "Please enter the 6-digit code", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            viewModel.verifyPasswordResetOtp(otp, userEmail)
        }
        findViewById<TextView>(R.id.tvResendOtp).setOnClickListener {
            viewModel.sendPasswordResetOtp(userEmail)
        }

        // Step 3: set new password
        val etNewPassword = findViewById<EditText>(R.id.etNewPassword)
        val etConfirmPassword = findViewById<EditText>(R.id.etConfirmPassword)
        findViewById<ImageView>(R.id.ivToggleNewPassword).setOnClickListener {
            togglePassword(etNewPassword, it as ImageView)
        }
        findViewById<ImageView>(R.id.ivToggleConfirmPassword).setOnClickListener {
            togglePassword(etConfirmPassword, it as ImageView)
        }
        findViewById<FrameLayout>(R.id.btnSetPassword).setOnClickListener {
            val newPwd = etNewPassword.text.toString()
            val confirmPwd = etConfirmPassword.text.toString()
            if (newPwd.length < 6) {
                Toast.makeText(this, "Password must be at least 6 characters", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (newPwd != confirmPwd) {
                Toast.makeText(this, "Passwords do not match", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            viewModel.resetPassword(userEmail, newPwd)
        }

        lifecycleScope.launch {
            viewModel.authState.collect { state ->
                when (state) {
                    is AuthState.OtpSent -> {
                        viewFlipper.displayedChild = 1
                        findViewById<TextView>(R.id.tvOtpEmailHint).text =
                            "We sent a 6-digit code to $userEmail"
                    }
                    is AuthState.OtpVerified -> {
                        viewFlipper.displayedChild = 2
                    }
                    is AuthState.PasswordResetSuccess -> {
                        Toast.makeText(this@ChangePasswordActivity,
                            "Password updated successfully!", Toast.LENGTH_LONG).show()
                        finish()
                    }
                    is AuthState.Error -> {
                        Toast.makeText(this@ChangePasswordActivity, state.message, Toast.LENGTH_LONG).show()
                        if (viewFlipper.displayedChild == 0) {
                            viewFlipper.displayedChild = 1
                        }
                    }
                    else -> {}
                }
            }
        }

        // Auto-send OTP on open
        if (userEmail.isNotEmpty()) {
            viewModel.sendPasswordResetOtp(userEmail)
        } else {
            Toast.makeText(this, "Session expired. Please log in again.", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun togglePassword(et: EditText, icon: ImageView) {
        val isHidden = et.inputType == (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        et.inputType = if (isHidden)
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        else
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        icon.setImageResource(if (isHidden) R.drawable.ic_eye else R.drawable.ic_eye_off)
        et.setSelection(et.text.length)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (viewFlipper.displayedChild > 0) {
            viewFlipper.displayedChild -= 1
        } else {
            super.onBackPressed()
        }
    }
}
