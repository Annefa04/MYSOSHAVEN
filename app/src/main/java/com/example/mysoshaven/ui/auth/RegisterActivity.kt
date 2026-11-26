package com.example.mysoshaven.ui.auth

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import android.widget.ViewFlipper
import androidx.core.content.ContextCompat
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.example.mysoshaven.R
import com.example.mysoshaven.data.model.User
import com.example.mysoshaven.viewmodel.AuthState
import com.example.mysoshaven.viewmodel.AuthViewModel
import com.example.mysoshaven.viewmodel.ViewModelFactory
import kotlinx.coroutines.launch

class RegisterActivity : AppCompatActivity() {
    private lateinit var viewFlipper: ViewFlipper
    private lateinit var viewModel: AuthViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_register)

        viewFlipper = findViewById(R.id.viewFlipper)
        viewModel = ViewModelProvider(this, ViewModelFactory(this))[AuthViewModel::class.java]

        // Gender dropdown — hint + Female / Male
        val spinnerGender = findViewById<Spinner>(R.id.spinnerGender)
        val genderOptions = listOf("Select Gender", "Female", "Male")
        val genderAdapter = object : ArrayAdapter<String>(this, R.layout.spinner_item_gender, genderOptions) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val tv = super.getView(position, convertView, parent) as TextView
                tv.setTextColor(
                    if (position == 0) ContextCompat.getColor(context, R.color.textColorGrey)
                    else ContextCompat.getColor(context, R.color.textColorDark)
                )
                return tv
            }
        }
        genderAdapter.setDropDownViewResource(R.layout.spinner_dropdown_item_group)
        spinnerGender?.adapter = genderAdapter

        // Sign In tab
        findViewById<TextView>(R.id.btnSignInTab).setOnClickListener {
            finish()
            overridePendingTransition(0, 0)
        }

        // Password visibility toggles (Step 1)
        val etRegPassword = findViewById<EditText>(R.id.etRegisterPassword)
        val etRegConfirm  = findViewById<EditText>(R.id.etRegisterConfirm)
        findViewById<ImageView>(R.id.ivToggleRegisterPassword).setOnClickListener {
            togglePassword(etRegPassword, it as ImageView)
        }
        findViewById<ImageView>(R.id.ivToggleRegisterConfirm).setOnClickListener {
            togglePassword(etRegConfirm, it as ImageView)
        }

        // Date of birth auto-format: user types digits, dashes inserted automatically
        setupDobAutoFormat(findViewById(R.id.etRegisterDOB))

        // Step navigation — goToStep() switches child AND resizes the flipper to fit it
        findViewById<FrameLayout>(R.id.btnContinueStep1).setOnClickListener { goToStep(1) }
        findViewById<FrameLayout>(R.id.btnBackStep2).setOnClickListener { goToStep(0) }
        findViewById<FrameLayout>(R.id.btnContinueStep2).setOnClickListener { goToStep(2) }
        findViewById<FrameLayout>(R.id.btnBackStep3).setOnClickListener { goToStep(1) }
        findViewById<FrameLayout>(R.id.btnContinueStep3).setOnClickListener { goToStep(3) }
        findViewById<FrameLayout>(R.id.btnBackStep4).setOnClickListener { goToStep(2) }

        // Set the correct height for Step 1 as soon as the flipper has laid out once
        viewFlipper.post { resizeFlipperToCurrentChild() }

        // Observe state
        lifecycleScope.launch {
            viewModel.authState.collect { state ->
                when (state) {
                    is AuthState.VerificationEmailSent -> {
                        // Account created — go to "Check your email" screen
                        val intent = Intent(this@RegisterActivity, EmailVerificationActivity::class.java)
                        intent.putExtra("email", state.email)
                        startActivity(intent)
                    }
                    is AuthState.Error -> {
                        Toast.makeText(this@RegisterActivity, state.message, Toast.LENGTH_LONG).show()
                    }
                    else -> {}
                }
            }
        }

        // "Create Account" → validate → register in DB → send OTP → navigate to verification
        findViewById<FrameLayout>(R.id.btnCreateAccount).setOnClickListener {
            val user = collectUserFields() ?: return@setOnClickListener
            viewModel.registerAndSendVerification(user)
        }
    }

    /**
     * Switches the ViewFlipper to the given step, then resizes the ViewFlipper's
     * height to match that step's content — otherwise a plain ViewFlipper keeps
     * the height of its TALLEST child (e.g. Step 3/4) even while showing a
     * shorter step (e.g. Step 1), leaving empty space below the Continue button.
     */
    private fun goToStep(step: Int) {
        viewFlipper.displayedChild = step
        resizeFlipperToCurrentChild()
    }

    private fun resizeFlipperToCurrentChild() {
        val child = viewFlipper.getChildAt(viewFlipper.displayedChild) ?: return
        viewFlipper.post {
            child.measure(
                View.MeasureSpec.makeMeasureSpec(viewFlipper.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            val params = viewFlipper.layoutParams
            params.height = child.measuredHeight
            viewFlipper.layoutParams = params
        }
    }

    private fun collectUserFields(): User? {
        val fullName = findViewById<EditText>(R.id.etRegisterName)?.text?.toString()?.trim() ?: ""
        val email = findViewById<EditText>(R.id.etRegisterEmail)?.text?.toString()?.trim() ?: ""
        val password = findViewById<EditText>(R.id.etRegisterPassword)?.text?.toString() ?: ""
        val confirm = findViewById<EditText>(R.id.etRegisterConfirm)?.text?.toString() ?: ""
        val phone = findViewById<EditText>(R.id.etRegisterPhone)?.text?.toString()?.trim() ?: ""
        val spinnerGender = findViewById<Spinner>(R.id.spinnerGender)
        val gender = spinnerGender?.selectedItem?.toString()?.takeIf { it != "Select Gender" } ?: ""
        val dob = findViewById<EditText>(R.id.etRegisterDOB)?.text?.toString()?.trim() ?: ""
        val address = findViewById<EditText>(R.id.etRegisterAddress)?.text?.toString()?.trim() ?: ""
        val city = findViewById<EditText>(R.id.etRegisterCity)?.text?.toString()?.trim() ?: ""
        val postcode = findViewById<EditText>(R.id.etRegisterPostcode)?.text?.toString()?.trim() ?: ""
        val stateLoc = findViewById<EditText>(R.id.etRegisterState)?.text?.toString()?.trim() ?: ""
        val emergName = findViewById<EditText>(R.id.etRegisterEmergencyName)?.text?.toString()?.trim() ?: ""
        val emergPhone = findViewById<EditText>(R.id.etRegisterEmergencyPhone)?.text?.toString()?.trim() ?: ""
        val emergRel = findViewById<EditText>(R.id.etRegisterEmergencyRelation)?.text?.toString()?.trim() ?: ""
        val emergEmailStr = findViewById<EditText>(R.id.etRegisterEmergencyEmail)?.text?.toString()?.trim() ?: ""
        val emergEmail = if (emergEmailStr.isEmpty()) null else emergEmailStr

        if (fullName.isEmpty() || email.isEmpty() || password.isEmpty() || phone.isEmpty() || address.isEmpty() || emergName.isEmpty()) {
            Toast.makeText(this, "Please fill out all required fields", Toast.LENGTH_SHORT).show()
            return null
        }
        if (gender.isEmpty()) {
            Toast.makeText(this, "Please select a gender", Toast.LENGTH_SHORT).show()
            return null
        }
        val dobRegex = Regex("""^\d{4}-\d{2}-\d{2}$""")
        if (!dobRegex.matches(dob)) {
            Toast.makeText(this, "Date of birth must be in YYYY-MM-DD format (e.g. 2000-01-25)", Toast.LENGTH_LONG).show()
            return null
        }
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            Toast.makeText(this, "Please enter a valid email address", Toast.LENGTH_SHORT).show()
            return null
        }
        if (password != confirm) {
            Toast.makeText(this, "Passwords do not match", Toast.LENGTH_SHORT).show()
            return null
        }
        if (password.length < 6) {
            Toast.makeText(this, "Password must be at least 6 characters", Toast.LENGTH_SHORT).show()
            return null
        }

        return User(
            fullName = fullName, email = email, passwordHash = password,
            phoneNumber = phone, dateOfBirth = dob, gender = gender,
            streetAddress = address, city = city, postcode = postcode, state = stateLoc,
            emergencyContactName = emergName, emergencyRelationship = emergRel,
            emergencyPhone = emergPhone, emergencyEmail = emergEmail
        )
    }

    private fun setupDobAutoFormat(et: EditText) {
        et.addTextChangedListener(object : TextWatcher {
            private var isFormatting = false
            private var prevLength = 0

            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                prevLength = s?.length ?: 0
            }

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(s: Editable?) {
                if (isFormatting || s == null) return
                isFormatting = true

                val digits = s.filter { it.isDigit() }
                val formatted = buildString {
                    digits.forEachIndexed { i, c ->
                        append(c)
                        if (i == 3 && digits.length > 4) append('-')
                        if (i == 5 && digits.length > 6) append('-')
                    }
                }

                if (s.toString() != formatted) {
                    s.replace(0, s.length, formatted)
                }

                isFormatting = false
            }
        })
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