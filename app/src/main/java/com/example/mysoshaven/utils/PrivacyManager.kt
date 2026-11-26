package com.example.mysoshaven.utils

import android.content.Context

object PrivacyManager {
    private const val PREF_NAME = "privacy_prefs"
    private const val SAFETY_PREF_NAME = "safety_prefs"

    // ── Privacy prefs ─────────────────────────────────────────────────────────

    fun isShareLocationEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean("share_location", true)

    fun isVisibleInCircles(context: Context): Boolean =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean("visible_in_circles", true)

    fun isSosAlertEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean("sos_alert", true)

    fun isAnalyticsEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean("analytics", false)

    fun isSmartWatchEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean("smartwatch_connected", false)  // off by default — user must opt in

    // ── Safety prefs ──────────────────────────────────────────────────────────

    fun isAutoSosEnabled(context: Context): Boolean =
        context.getSharedPreferences(SAFETY_PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean("auto_sos", true)

    fun isPushNotificationEnabled(context: Context): Boolean =
        context.getSharedPreferences(SAFETY_PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean("notify_push", true)

    fun isWhatsAppAlertEnabled(context: Context): Boolean =
        context.getSharedPreferences(SAFETY_PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean("notify_whatsapp", true)

    fun isSoundVibrationEnabled(context: Context): Boolean =
        context.getSharedPreferences(SAFETY_PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean("notify_sound", true)
}
