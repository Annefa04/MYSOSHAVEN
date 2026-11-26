package com.example.mysoshaven.utils

import android.content.Context

class SessionManager(context: Context) {
    private val prefs = context.getSharedPreferences("mysoshaven_prefs", Context.MODE_PRIVATE)

    fun setLoginState(isLoggedIn: Boolean) {
        prefs.edit().putBoolean("IS_LOGGED_IN", isLoggedIn).apply()
    }

    fun isLoggedIn(): Boolean {
        return prefs.getBoolean("IS_LOGGED_IN", false)
    }

    fun saveUserEmail(email: String) {
        prefs.edit().putString("USER_EMAIL", email).apply()
    }

    fun getUserEmail(): String? {
        return prefs.getString("USER_EMAIL", null)
    }

    fun saveUserId(userId: Int) {
        prefs.edit().putInt("USER_ID", userId).apply()
    }

    fun getUserId(): Int {
        return prefs.getInt("USER_ID", -1)
    }

    fun saveUserName(name: String) {
        prefs.edit().putString("USER_NAME", name).apply()
    }

    fun getUserName(): String? {
        return prefs.getString("USER_NAME", null)
    }

    fun saveFcmToken(token: String) {
        prefs.edit().putString("FCM_TOKEN", token).apply()
    }

    fun getFcmToken(): String? {
        return prefs.getString("FCM_TOKEN", null)
    }
}
