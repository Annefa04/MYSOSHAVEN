package com.example.mysoshaven.network

import android.util.Base64
import android.util.Log
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Parameters
import io.ktor.http.contentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

class NotificationService {
    private val client = HttpClient()

    // GREEN API CONFIGURATION
    private val GREEN_API_HOST        = "https://7107.api.greenapi.com"
    private val GREEN_API_MEDIA_HOST  = "https://7107.api.greenapi.com"
    private val GREEN_API_ID_INSTANCE = "7107642149"
    private val GREEN_API_TOKEN       = "b6195279c873496aa49c44566f29708d38c26517e53441988a"

    // FIREBASE SERVER KEY
    private val FCM_SERVER_KEY = "AAAAxxxxxxxx:APA91bxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"

    private fun normalisePhone(raw: String): String {
        var clean = raw.filter { it.isDigit() }
        if (clean.startsWith("0")) clean = "60" + clean.substring(1)
        else if (!clean.startsWith("60")) clean = "60$clean"
        return clean
    }

    suspend fun sendWhatsAppMessage(toPhone: String, message: String): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                val cleanPhone = normalisePhone(toPhone)
                val chatId = "$cleanPhone@c.us"

                Log.d("NotificationService", "WhatsApp SEND → raw='$toPhone'  chatId='$chatId'")

                val url = "$GREEN_API_HOST/waInstance$GREEN_API_ID_INSTANCE/sendMessage/$GREEN_API_TOKEN"
                val jsonBody = JSONObject().apply {
                    put("chatId", chatId)
                    put("message", message)
                }

                val response = client.post(url) {
                    contentType(ContentType.Application.Json)
                    setBody(jsonBody.toString())
                }

                val responseBody = response.bodyAsText()
                if (response.status.value in 200..299) {
                    Log.d("NotificationService", "GREEN API OK [$chatId] body=$responseBody")
                    true
                } else {
                    Log.e("NotificationService", "GREEN API FAILED [$chatId] status=${response.status} body=$responseBody")
                    false
                }
            } catch (e: Exception) {
                Log.e("NotificationService", "GREEN API Error for '$toPhone'", e)
                false
            }
        }
    }

    suspend fun sendPushNotification(toToken: String, title: String, body: String): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                val url = "https://fcm.googleapis.com/fcm/send"

                val json = JSONObject().apply {
                    put("to", toToken)
                    put("priority", "high")
                    val notification = JSONObject().apply {
                        put("title", title)
                        put("body", body)
                        put("sound", "emergency_sound.mp3")
                    }
                    put("notification", notification)
                    val data = JSONObject().apply {
                        put("type", "SOS_ALERT")
                        put("urgent", "true")
                    }
                    put("data", data)
                }

                val response = client.post(url) {
                    header("Authorization", "key=$FCM_SERVER_KEY")
                    contentType(ContentType.Application.Json)
                    setBody(json.toString())
                }

                Log.d("NotificationService", "FCM Response: ${response.status}")
                response.status.value in 200..299
            } catch (e: Exception) {
                Log.e("NotificationService", "FCM Error", e)
                false
            }
        }
    }
}
