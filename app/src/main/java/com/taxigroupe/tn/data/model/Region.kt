package com.taxigroupe.tn.data.model

/**
 * Quartier / délégation : frontières admin (polygones OSM), pas un rectangle.
 * Peut contenir plusieurs anneaux (ex. Bab Bhar + Médina).
 */
data class Region(
    val id: String,
    val cityId: String,
    val name: String,
    val minLat: Double,
    val maxLat: Double,
    val minLng: Double,
    val maxLng: Double,
    /** Premier anneau (compat). */
    val polygon: List<LatLngPoint> = emptyList(),
    /** Tous les anneaux de la région (MultiPolygon). */
    val polygons: List<List<LatLngPoint>> = emptyList(),
    val enabled: Boolean = true
) {
    fun rings(): List<List<LatLngPoint>> {
        if (polygons.isNotEmpty()) return polygons.filter { it.size >= 3 }
        if (polygon.size >= 3) return listOf(polygon)
        return emptyList()
    }

    fun contains(lat: Double, lng: Double): Boolean {
        val rings = rings()
        if (rings.isNotEmpty()) return rings.any { pointInPolygon(lat, lng, it) }
        return lat in minLat..maxLat && lng in minLng..maxLng
    }

    companion object {
        fun fromPolygons(
            id: String,
            cityId: String,
            name: String,
            rings: List<List<LatLngPoint>>,
            enabled: Boolean = true
        ): Region {
            val valid = rings.filter { it.size >= 3 }
            require(valid.isNotEmpty()) { "Aucun polygone région" }
            val all = valid.flatten()
            return Region(
                id = id,
                cityId = cityId,
                name = name,
                minLat = all.minOf { it.lat },
                maxLat = all.maxOf { it.lat },
                minLng = all.minOf { it.lng },
                maxLng = all.maxOf { it.lng },
                polygon = valid.first(),
                polygons = valid,
                enabled = enabled
            )
        }

        fun fromPolygon(
            id: String,
            cityId: String,
            name: String,
            polygon: List<LatLngPoint>,
            enabled: Boolean = true
        ): Region = fromPolygons(id, cityId, name, listOf(polygon), enabled)

        fun pointInPolygon(lat: Double, lng: Double, ring: List<LatLngPoint>): Boolean {
            var inside = false
            var j = ring.size - 1
            for (i in ring.indices) {
                val yi = ring[i].lat
                val xi = ring[i].lng
                val yj = ring[j].lat
                val xj = ring[j].lng
                val intersect =
                    ((yi > lat) != (yj > lat)) &&
                        (lng < (xj - xi) * (lat - yi) / (yj - yi + 1e-15) + xi)
                if (intersect) inside = !inside
                j = i
            }
            return inside
        }
    }
}
