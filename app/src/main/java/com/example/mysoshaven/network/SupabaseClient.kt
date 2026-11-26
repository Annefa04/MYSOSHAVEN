package com.example.mysoshaven.network

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.serializer.KotlinXSerializer
import io.github.jan.supabase.storage.Storage
import kotlinx.serialization.json.Json

object SupabaseClient {
    private const val SUPABASE_URL = "https://pvqtnfaglaobgeytudtj.supabase.co"
    private const val SUPABASE_KEY = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6InB2cXRuZmFnbGFvYmdleXR1ZHRqIiwicm9sZSI6ImFub24iLCJpYXQiOjE3NzYxODU5MDQsImV4cCI6MjA5MTc2MTkwNH0.XfPYv3Os2SfkgjWp1rMMj8KwHM9f6ZbYyHKfQXfBCW4"

    val client: SupabaseClient by lazy {
        createSupabaseClient(
            supabaseUrl = SUPABASE_URL,
            supabaseKey = SUPABASE_KEY
        ) {
            install(Postgrest)
            install(Realtime)
            install(Storage)
            defaultSerializer = KotlinXSerializer(Json {
                ignoreUnknownKeys = true
                isLenient = true
                coerceInputValues = true   // null for non-nullable field with default → use default
            })
        }
    }
}
