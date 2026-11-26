package com.example.mysoshaven.ui.auth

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
import com.example.mysoshaven.viewmodel.AuthState
import com.example.mysoshaven.viewmodel.AuthViewModel
import com.example.mysoshaven.viewmodel.ViewModelFactory
import kotlinx.coroutines.launch

class ForgotPasswordActivity : AppCompatActivity() {
    private lateinit var viewFlipper: ViewFlipper
    private lateinit var viewModel: AuthViewModel
    private var verifiedEmail: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_forgot_password)

        viewFlipper = findViewById(R.id.viewFlipper)
        viewModel = ViewModelProvider(this, ViewModelFactory(this))[AuthViewModel::class.java]

        // Step 1: send OTP
        val etEmail = findViewById<EditText>(R.id.etEmail)
        findViewById<FrameLayout>(R.id.btnSendReset).setOnClickListener {
            val email = etEmail.text.toString().trim()
            if (email.isEmpty()) {
                Toast.makeText(this, "Please enter your email address", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                Toast.makeText(this, "Please enter a valid email address", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            viewModel.sendPasswordResetOtp(email)
        }

        // Step 2: verify OTP
        val etOtp = findViewById<EditText>(R.id.etOtp)
        findViewById<FrameLayout>(R.id.btnVerifyOtp).setOnClickListener {
            val otp = etOtp.text.toString().trim()
            if (otp.length != 6) {
                Toast.makeText(this, "Please enter the 6-digit code", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            viewModel.verifyPasswordResetOtp(otp, verifiedEmail)
        }
        findViewById<TextView>(R.id.tvResendOtp).setOnClickListener {
            if (verifiedEmail.isNotEmpty()) {
                viewModel.sendPasswordResetOtp(verifiedEmail)
            }
        }

        // Step 3: reset password
        val etNewPassword = findViewById<EditText>(R.id.etNewPassword)
        val etConfirmPassword = findViewById<EditText>(R.id.etConfirmPassword)
        findViewById<ImageView>(R.id.ivToggleNewPassword).setOnClickListener {
            togglePassword(etNewPassword, it as ImageView)
        }
        findViewById<ImageView>(R.id.ivToggleConfirmPassword).setOnClickListener {
            togglePassword(etConfirmPassword, it as ImageView)
        }
        findViewById<FrameLayout>(R.id.btnResetPassword).setOnClickListener {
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
            viewModel.resetPassword(verifiedEmail, newPwd)
        }

        // Back to login
        findViewById<TextView>(R.id.tvBackToLogin).setOnClickListener { finish() }

        // Observe state
        lifecycleScope.launch {
            viewModel.authState.collect { state ->
                when (state) {
                    is AuthState.OtpSent -> {
                        verifiedEmail = state.email
                        viewFlipper.displayedChild = 1
                        findViewById<TextView>(R.id.tvOtpEmailHint)?.text =
                            "We sent a 6-digit code to ${state.email}"
                        Toast.makeText(
                            this@ForgotPasswordActivity,
                            "OTP sent to ${state.email}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    is AuthState.OtpVerified -> {
                        verifiedEmail = state.email
                        viewFlipper.displayedChild = 2
                    }
                    is AuthState.PasswordResetSuccess -> {
                        Toast.makeText(
                            this@ForgotPasswordActivity,
                            "Password reset successfully! Please login with your new password.",
                            Toast.LENGTH_LONG
                        ).show()
                        finish()
                    }
                    is AuthState.Error -> {
                        Toast.makeText(this@ForgotPasswordActivity, state.message, Toast.LENGTH_LONG).show()
                    }
                    else -> {}
                }
            }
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
