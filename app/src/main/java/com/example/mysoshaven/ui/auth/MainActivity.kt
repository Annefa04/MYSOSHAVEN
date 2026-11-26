package com.example.mysoshaven.ui.auth

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.mysoshaven.R
import com.example.mysoshaven.ui.home.HomeActivity
import com.example.mysoshaven.utils.SessionManager
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        val factory = com.example.mysoshaven.viewmodel.ViewModelFactory(this)
        val viewModel = androidx.lifecycle.ViewModelProvider(this, factory)[com.example.mysoshaven.viewmodel.AuthViewModel::class.java]

        lifecycleScope.launch {
            viewModel.authState.collect { state ->
                when (state) {
                    is com.example.mysoshaven.viewmodel.AuthState.Success -> {
                        android.widget.Toast.makeText(this@MainActivity, "Login Successful!", android.widget.Toast.LENGTH_SHORT).show()
                        val intent = Intent(this@MainActivity, HomeActivity::class.java)
                        startActivity(intent)
                        finish()
                    }
                    is com.example.mysoshaven.viewmodel.AuthState.Error -> {
                        android.widget.Toast.makeText(this@MainActivity, state.message, android.widget.Toast.LENGTH_LONG).show()
                    }
                    else -> {}
                }
            }
        }

        // Password visibility toggle
        val etLoginPassword = findViewById<EditText>(R.id.etLoginPassword)
        val ivToggleLoginPassword = findViewById<ImageView>(R.id.ivToggleLoginPassword)
        ivToggleLoginPassword.setOnClickListener {
            togglePassword(etLoginPassword, ivToggleLoginPassword)
        }

        val btnSignInView = findViewById<FrameLayout>(R.id.btnSignInView)
        btnSignInView.setOnClickListener {
            val emailStr = findViewById<android.widget.EditText>(R.id.etLoginEmail)?.text?.toString()?.trim() ?: ""
            val passwordStr = findViewById<android.widget.EditText>(R.id.etLoginPassword)?.text?.toString() ?: ""

            if (emailStr.isEmpty() || passwordStr.isEmpty()) {
                android.widget.Toast.makeText(this, "Please enter email and password", android.widget.Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            viewModel.login(emailStr, passwordStr)
        }

        val btnSignUpTab = findViewById<android.widget.TextView>(R.id.btnSignUpTab)
        btnSignUpTab.setOnClickListener {
            startActivity(Intent(this, com.example.mysoshaven.ui.auth.RegisterActivity::class.java))
            overridePendingTransition(0, 0)
        }

        val tvForgotPassword = findViewById<android.widget.TextView>(R.id.tvForgotPassword)
        tvForgotPassword.setOnClickListener {
            startActivity(Intent(this, com.example.mysoshaven.ui.auth.ForgotPasswordActivity::class.java))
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
}