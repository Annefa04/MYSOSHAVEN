package com.example.mysoshaven.repository

import android.location.Location
import android.util.Log
import com.example.mysoshaven.data.model.SafeZone
import com.example.mysoshaven.data.model.SafeZoneType
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import io.ktor.client.request.header

@Serializable
data class OverpassResponse(
    val elements: List<OverpassElement>
)

@Serializable
data class OverpassCenter(
    val lat: Double = 0.0,
    val lon: Double = 0.0
)

@Serializable
data class OverpassElement(
    val type: String,
    val id: Long,
    val lat: Double = 0.0,   // present for nodes; absent for ways (use center instead)
    val lon: Double = 0.0,
    val center: OverpassCenter? = null,
    val tags: Map<String, String>? = null
) {
    // Nodes have lat/lon directly; ways/relations have coordinates under "center"
    val actualLat: Double get() = if (lat != 0.0) lat else center?.lat ?: 0.0
    val actualLon: Double get() = if (lon != 0.0) lon else center?.lon ?: 0.0
}

class OverpassRepository {
    companion object {
        private const val TAG = "OverpassRepository"

        // Public Overpass instances, tried in order. Confirmed via a real-device
        // SocketTimeoutException that overpass-api.de's server (165.55.144.139:443)
        // refuses/never completes the TCP handshake from this network — a genuine
        // server/routing outage, not a device connectivity or app bug. Falling back
        // to independently-hosted mirrors instead of hardcoding a single point of failure.
        private val MIRRORS = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter",
            "https://overpass.private.coffee/api/interpreter"
        )
    }

    private val client = HttpClient(Android) {
        engine {
            connectTimeout = 8_000    // 8 s to open the TCP connection, per mirror
            socketTimeout  = 20_000   // 20 s to receive the response body, per mirror
        }
    }
    private val json = Json { ignoreUnknownKeys = true }

    // Last successful result — served as a fallback if every mirror fails, so a
    // temporary Overpass outage doesn't blank out zones the user already saw.
    private var lastGoodZones: List<SafeZone>? = null

    suspend fun getNearbySafeZones(lat: Double, lon: Double, radiusMeters: Int = 20000): Result<List<SafeZone>> {
        // Include both node and way elements — in many countries (including Malaysia)
        // hospitals, police stations and clinics are mapped as building outlines (ways)
        // rather than point nodes. "out center;" returns a computed centre lat/lon for ways.
        val query = """
            [out:json];
            (
              node["amenity"="hospital"](around:$radiusMeters,$lat,$lon);
              way["amenity"="hospital"](around:$radiusMeters,$lat,$lon);
              node["amenity"="police"](around:$radiusMeters,$lat,$lon);
              way["amenity"="police"](around:$radiusMeters,$lat,$lon);
              node["amenity"="clinic"](around:$radiusMeters,$lat,$lon);
              way["amenity"="clinic"](around:$radiusMeters,$lat,$lon);
              node["emergency"="shelter"](around:$radiusMeters,$lat,$lon);
              node["amenity"="fire_station"](around:$radiusMeters,$lat,$lon);
              way["amenity"="fire_station"](around:$radiusMeters,$lat,$lon);
              node["shop"="convenience"](around:$radiusMeters,$lat,$lon);
              node["amenity"="pharmacy"](around:$radiusMeters,$lat,$lon);
              way["amenity"="pharmacy"](around:$radiusMeters,$lat,$lon);
            );
            out center;
        """.trimIndent()

        var lastError: Exception = IllegalStateException("No Overpass mirrors configured")

        for (mirror in MIRRORS) {
            try {
                val response: HttpResponse = client.post(mirror) {
                    header("User-Agent", "MySOSHavenApp/1.0 (Student Project)")
                    setBody(query)
                }
                if (!response.status.isSuccess()) {
                    Log.w(TAG, "$mirror returned HTTP ${response.status.value} — trying next mirror")
                    lastError = Exception("HTTP ${response.status.value} from $mirror")
                    continue
                }

                val responseStr = response.bodyAsText()
                val parsed = json.decodeFromString<OverpassResponse>(responseStr)

                val safeZones = parsed.elements.mapNotNull { element ->
                    val type = SafeZoneType.fromOverpass(element.tags) ?: return@mapNotNull null
                    val eLat = element.actualLat
                    val eLon = element.actualLon
                    // Skip elements with no usable coordinates
                    if (eLat == 0.0 && eLon == 0.0) return@mapNotNull null
                    val name = element.tags?.get("name") ?: type.displayName
                    val addr = buildAddress(element.tags)

                    val results = FloatArray(1)
                    Location.distanceBetween(lat, lon, eLat, eLon, results)
                    val distance = results[0].toDouble()

                    SafeZone(
                        id = element.id,
                        name = name,
                        type = type,
                        latitude = eLat,
                        longitude = eLon,
                        distanceMeters = distance,
                        address = addr
                    )
                }.sortedBy { it.distanceMeters } // Sort from nearest to farthest

                lastGoodZones = safeZones
                return Result.success(safeZones)
            } catch (e: Exception) {
                Log.w(TAG, "$mirror failed: ${e.message} — trying next mirror")
                lastError = e
            }
        }

        // All mirrors failed — fall back to the last successful fetch rather than
        // showing an empty/error state, if we have one to offer.
        lastGoodZones?.let { cached ->
            Log.w(TAG, "All Overpass mirrors failed — serving ${cached.size} cached zones from the last successful fetch")
            return Result.success(cached)
        }

        lastError.printStackTrace()
        return Result.failure(lastError)
    }

    private fun buildAddress(tags: Map<String, String>?): String {
        if (tags == null) return ""
        val street = tags["addr:street"]
        val city = tags["addr:city"]
        val postcode = tags["addr:postcode"]

        val parts = listOfNotNull(street, city, postcode).filter { it.isNotBlank() }
        if (parts.isNotEmpty()) return parts.joinToString(", ")

        return tags["addr:full"] ?: ""
    }
}
