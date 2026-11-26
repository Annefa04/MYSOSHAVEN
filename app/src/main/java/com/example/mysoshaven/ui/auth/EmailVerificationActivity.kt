package com.example.mysoshaven.ui.auth

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.example.mysoshaven.R
import com.example.mysoshaven.viewmodel.AuthState
import com.example.mysoshaven.viewmodel.AuthViewModel
import com.example.mysoshaven.viewmodel.ViewModelFactory
import kotlinx.coroutines.launch

class EmailVerificationActivity : AppCompatActivity() {

    private lateinit var viewModel: AuthViewModel
    private lateinit var email: String

    private lateinit var tvEmailSentTo: TextView
    private lateinit var progressCheck: ProgressBar
    private lateinit var btnIveVerified: FrameLayout
    private lateinit var btnResendEmail: FrameLayout
    private lateinit var tvBackToLogin: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_email_verification)

        email = intent.getStringExtra("email") ?: ""
        viewModel = ViewModelProvider(this, ViewModelFactory(this))[AuthViewModel::class.java]

        tvEmailSentTo = findViewById(R.id.tvEmailSentTo)
        progressCheck = findViewById(R.id.progressCheck)
        btnIveVerified = findViewById(R.id.btnIveVerified)
        btnResendEmail = findViewById(R.id.btnResendEmail)
        tvBackToLogin = findViewById(R.id.tvBackToLogin)

        if (email.isNotEmpty()) {
            tvEmailSentTo.text = "A verification link has been sent to:\n$email"
        }

        // User clicked the link in email and came back — check DB
        btnIveVerified.setOnClickListener {
            if (email.isNotEmpty()) {
                viewModel.checkVerificationStatus(email)
            }
        }

        // Resend the verification email
        btnResendEmail.setOnClickListener {
            if (email.isNotEmpty()) {
                viewModel.resendVerificationEmail(email)
            }
        }

        tvBackToLogin.setOnClickListener { goToLogin() }

        lifecycleScope.launch {
            viewModel.authState.collect { state ->
                when (state) {
                    is AuthState.Loading -> {
                        progressCheck.visibility = View.VISIBLE
                        btnIveVerified.isEnabled = false
                        btnResendEmail.isEnabled = false
                    }
                    is AuthState.EmailVerified -> {
                        progressCheck.visibility = View.GONE
                        Toast.makeText(
                            this@EmailVerificationActivity,
                            "Email verified! You can now log in.",
                            Toast.LENGTH_LONG
                        ).show()
                        goToLogin()
                    }
                    is AuthState.VerificationEmailSent -> {
                        progressCheck.visibility = View.GONE
                        btnIveVerified.isEnabled = true
                        btnResendEmail.isEnabled = true
                        Toast.makeText(
                            this@EmailVerificationActivity,
                            "Verification email resent to $email",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    is AuthState.Error -> {
                        progressCheck.visibility = View.GONE
                        btnIveVerified.isEnabled = true
                        btnResendEmail.isEnabled = true
                        Toast.makeText(this@EmailVerificationActivity, state.message, Toast.LENGTH_LONG).show()
                    }
                    else -> {
                        progressCheck.visibility = View.GONE
                        btnIveVerified.isEnabled = true
                        btnResendEmail.isEnabled = true
                    }
                }
            }
        }
    }

    private fun goToLogin() {
        val intent = Intent(this, MainActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
        finish()
    }
}
