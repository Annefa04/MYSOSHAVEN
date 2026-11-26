package com.example.mysoshaven.data.model

data class SafeZone(
    val id: Long,
    val name: String,
    val type: SafeZoneType,
    val latitude: Double,
    val longitude: Double,
    val distanceMeters: Double = 0.0,
    val address: String = ""
)

enum class SafeZoneType(val displayName: String, val colorHex: String) {
    HOSPITAL("Hospital / Clinic", "#F44336"),
    POLICE("Police Station", "#2196F3"),
    SHELTER("Emergency Shelter", "#4CAF50"),
    FIRE_STATION("Fire Station", "#FF5722"),
    CONVENIENCE("24/7 Convenience Store", "#FF9800"),
    PHARMACY("Pharmacy", "#9C27B0");

    companion object {
        fun fromOverpass(tags: Map<String, String>?): SafeZoneType? {
            if (tags == null) return null
            if (tags["amenity"] == "hospital" || tags["amenity"] == "clinic") return HOSPITAL
            if (tags["amenity"] == "police") return POLICE
            if (tags["emergency"] == "shelter" || tags["amenity"] == "shelter" || tags["emergency"] == "assembly_point") return SHELTER
            if (tags["amenity"] == "fire_station") return FIRE_STATION
            if (tags["shop"] == "convenience") return CONVENIENCE
            if (tags["amenity"] == "pharmacy") return PHARMACY
            return null
        }
    }
}
