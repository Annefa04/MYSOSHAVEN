package com.example.mysoshaven.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.mysoshaven.data.model.User
import com.example.mysoshaven.repository.AuthRepository
import com.example.mysoshaven.utils.EmailService
import com.example.mysoshaven.utils.OtpManager
import com.example.mysoshaven.utils.SessionManager
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.UUID

class AuthViewModel(private val repository: AuthRepository, private val sessionManager: SessionManager) : ViewModel() {

    private val _authState = MutableStateFlow<AuthState>(AuthState.Idle)
    val authState: StateFlow<AuthState> = _authState

    private val _uploadState = MutableStateFlow<UploadState>(UploadState.Idle)
    val uploadState: StateFlow<UploadState> = _uploadState

    var currentUser: User? = null
        private set

    fun fetchCurrentUser() {
        val email = sessionManager.getUserEmail()
        val userId = sessionManager.getUserId()

        _authState.value = AuthState.Loading
        viewModelScope.launch {
            if (!email.isNullOrEmpty()) {
                val result = repository.getUserByEmail(email)
                if (result.isSuccess) {
                    currentUser = result.getOrNull()
                    _authState.value = AuthState.Success(currentUser!!)
                } else {
                    _authState.value = AuthState.Error(result.exceptionOrNull()?.message ?: "Failed to fetch user")
                }
            } else if (userId != -1) {
                val result = repository.getUserById(userId)
                if (result.isSuccess) {
                    currentUser = result.getOrNull()
                    _authState.value = AuthState.Success(currentUser!!)
                } else {
                    _authState.value = AuthState.Error(result.exceptionOrNull()?.message ?: "Failed to fetch user")
                }
            } else {
                val result = repository.getUserById(5)
                if (result.isSuccess) {
                    currentUser = result.getOrNull()
                    _authState.value = AuthState.Success(currentUser!!)
                } else {
                    _authState.value = AuthState.Error("No active session and fallback failed")
                }
            }
        }
    }

    fun login(email: String, password: String) {
        _authState.value = AuthState.Loading
        viewModelScope.launch {
            val result = repository.login(email, password)
            if (result.isSuccess) {
                currentUser = result.getOrNull()

                // Block login until email is verified
                if (currentUser?.isVerified != true) {
                    _authState.value = AuthState.Error(
                        "Your email is not verified yet.\nPlease check your inbox and click the verification link."
                    )
                    return@launch
                }

                sessionManager.setLoginState(true)
                currentUser?.userId?.let { sessionManager.saveUserId(it) }
                currentUser?.fullName?.let { sessionManager.saveUserName(it) }
                currentUser?.email?.let { sessionManager.saveUserEmail(it) }

                currentUser?.userId?.let { uid ->
                    try {
                        val token = FirebaseMessaging.getInstance().token.await()
                        repository.updateFcmToken(uid, token)
                    } catch (e: Exception) {
                        android.util.Log.e("AuthViewModel", "Failed to update FCM token", e)
                    }
                }

                _authState.value = AuthState.Success(currentUser!!)
            } else {
                _authState.value = AuthState.Error(result.exceptionOrNull()?.message ?: "Login failed")
            }
        }
    }

    // ── Registration with email link verification ──────────────────────────────

    fun registerAndSendVerification(user: User) {
        _authState.value = AuthState.Loading
        viewModelScope.launch {
            val token = UUID.randomUUID().toString()
            val userWithToken = user.copy(verificationToken = token)

            val regResult = repository.register(userWithToken)
            if (regResult.isFailure) {
                _authState.value = AuthState.Error(
                    regResult.exceptionOrNull()?.message ?: "Registration failed"
                )
                return@launch
            }

            // HTTPS link — works in all email clients (Gmail, Outlook, etc.)
            val verificationLink =
                "https://pvqtnfaglaobgeytudtj.supabase.co/functions/v1/verify-email?token=$token"
            val firstName = user.fullName.split(" ").firstOrNull() ?: user.fullName
            val htmlBody = EmailService.buildVerificationEmailHtml(firstName, verificationLink)
            EmailService.sendHtmlEmail(
                to = user.email,
                subject = "MySOS Haven – Verify Your Email Address",
                htmlBody = htmlBody
            )
            _authState.value = AuthState.VerificationEmailSent(user.email)
        }
    }

    fun resendVerificationEmail(email: String) {
        viewModelScope.launch {
            val token = UUID.randomUUID().toString()
            repository.updateVerificationToken(email, token)

            val verificationLink =
                "https://pvqtnfaglaobgeytudtj.supabase.co/functions/v1/verify-email?token=$token"
            val firstName = email.substringBefore("@")
            val htmlBody = EmailService.buildVerificationEmailHtml(firstName, verificationLink)
            val result = EmailService.sendHtmlEmail(
                to = email,
                subject = "MySOS Haven – Verify Your Email Address",
                htmlBody = htmlBody
            )
            _authState.value = if (result.isSuccess) {
                AuthState.VerificationEmailSent(email)
            } else {
                AuthState.Error("Failed to resend verification email. Please try again.")
            }
        }
    }

    fun checkVerificationStatus(email: String) {
        _authState.value = AuthState.Loading
        viewModelScope.launch {
            val result = repository.getUserByEmail(email)
            if (result.isSuccess) {
                val user = result.getOrNull()
                if (user?.isVerified == true) {
                    _authState.value = AuthState.EmailVerified
                } else {
                    _authState.value = AuthState.Error(
                        "Email not verified yet.\nPlease click the link in your email first, then tap this button."
                    )
                }
            } else {
                _authState.value = AuthState.Error("Unable to check status. Please try again.")
            }
        }
    }

    // ── Forgot Password OTP ───────────────────────────────────────────────────

    fun sendPasswordResetOtp(email: String) {
        _authState.value = AuthState.Loading
        viewModelScope.launch {
            val userResult = repository.getUserByEmail(email)
            if (userResult.isFailure) {
                _authState.value = AuthState.Error("No account found with this email address.")
                return@launch
            }
            val otp = OtpManager.generate(email)
            val body = EmailService.buildOtpEmailBody("Password Reset", otp)
            val result = EmailService.sendEmail(email, "MySOS Haven – Password Reset Code", body)
            _authState.value = if (result.isSuccess) {
                AuthState.OtpSent(email)
            } else {
                AuthState.Error("Failed to send reset email. Please try again.")
            }
        }
    }

    fun verifyPasswordResetOtp(otp: String, email: String) {
        if (OtpManager.verify(email, otp)) {
            _authState.value = AuthState.OtpVerified(email)
        } else {
            _authState.value = AuthState.Error("Invalid or expired code. Please try again.")
        }
    }

    fun resetPassword(email: String, newPassword: String) {
        _authState.value = AuthState.Loading
        viewModelScope.launch {
            val result = repository.updatePassword(email, newPassword)
            if (result.isSuccess) {
                OtpManager.clear()
                _authState.value = AuthState.PasswordResetSuccess
            } else {
                _authState.value = AuthState.Error(result.exceptionOrNull()?.message ?: "Failed to reset password.")
            }
        }
    }

    fun uploadProfilePicture(userId: Int, imageBytes: ByteArray, extension: String = "jpg") {
        _uploadState.value = UploadState.Loading
        viewModelScope.launch {
            val result = repository.uploadProfilePicture(userId, imageBytes, extension)
            if (result.isSuccess) {
                val url = result.getOrNull()!!
                currentUser = currentUser?.copy(profilePictureUrl = url)
                _uploadState.value = UploadState.Success(url)
            } else {
                _uploadState.value = UploadState.Error(result.exceptionOrNull()?.message ?: "Upload failed")
            }
        }
    }
}

sealed class AuthState {
    object Idle : AuthState()
    object Loading : AuthState()
    object EmailVerified : AuthState()
    object PasswordResetSuccess : AuthState()
    data class Success(val user: User) : AuthState()
    data class Error(val message: String) : AuthState()
    data class VerificationEmailSent(val email: String) : AuthState()
    data class OtpSent(val email: String) : AuthState()
    data class OtpVerified(val email: String) : AuthState()
}

sealed class UploadState {
    object Idle : UploadState()
    object Loading : UploadState()
    data class Success(val url: String) : UploadState()
    data class Error(val message: String) : UploadState()
}
