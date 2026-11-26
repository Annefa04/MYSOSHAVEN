package com.example.mysoshaven

object AppConfig {
    // Update this after running: firebase deploy --only hosting
    // Your URL will look like: https://your-project-id.web.app
    const val INVITE_BASE_URL = "https://soshaven-28897.web.app/join"

    fun inviteLink(token: String): String = "$INVITE_BASE_URL?token=$token"
}
