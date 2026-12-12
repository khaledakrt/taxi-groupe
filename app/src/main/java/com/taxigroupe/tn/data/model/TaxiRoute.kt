package com.taxigroupe.tn.data.model

/**
 * Ligne fixe de taxi groupe à l'intérieur d'une ville.
 * Le chauffeur ne circule pas partout : uniquement sur ce chemin.
 */
data class LatLngPoint(
    val lat: Double,
    val lng: Double
)

data class RouteStop(
    val name: String,
    val lat: Double,
    val lng: Double
)

data class TaxiRoute(
    val id: String,
    val cityId: String,
    /** Région où la ligne est visible / opérée. */
    val regionId: String = "",
    val name: String,
    val description: String,
    /** Tracé exact du trajet (polyline). */
    val path: List<LatLngPoint>,
    val stops: List<RouteStop>
) {
    fun center(): LatLngPoint {
        if (path.isEmpty()) return LatLngPoint(0.0, 0.0)
        return LatLngPoint(
            path.map { it.lat }.average(),
            path.map { it.lng }.average()
        )
    }
}
