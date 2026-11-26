package com.example.mysoshaven.utils

object OtpManager {
    private const val OTP_EXPIRY_MS = 5 * 60 * 1000L // 5 minutes

    @Volatile private var currentOtp: String? = null
    @Volatile private var generatedAt: Long = 0L
    @Volatile private var targetEmail: String? = null

    fun generate(email: String): String {
        val otp = (100000..999999).random().toString()
        currentOtp = otp
        generatedAt = System.currentTimeMillis()
        targetEmail = email
        return otp
    }

    fun verify(email: String, input: String): Boolean {
        val expired = System.currentTimeMillis() - generatedAt > OTP_EXPIRY_MS
        return !expired && email == targetEmail && input == currentOtp
    }

    fun clear() {
        currentOtp = null
        generatedAt = 0L
        targetEmail = null
    }
}
