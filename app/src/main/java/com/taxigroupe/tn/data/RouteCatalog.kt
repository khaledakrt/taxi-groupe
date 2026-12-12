package com.taxigroupe.tn.data

import android.location.Location
import com.taxigroupe.tn.data.model.LatLngPoint
import com.taxigroupe.tn.data.model.RouteStop
import com.taxigroupe.tn.data.model.TaxiRoute

/**
 * Catalogue des lignes fixes par ville (MVP démo Tunis).
 * Plus tard : Firestore `routes/{id}`.
 */
object RouteCatalog {

    val all: List<TaxiRoute> = listOf(
        TaxiRoute(
            id = "tunis_lac_centre",
            cityId = "tunis",
            regionId = "tunis_ariana",
            name = "Lac ↔ Centre-ville",
            description = "Berges du Lac → Avenue Habib Bourguiba",
            path = listOf(
                LatLngPoint(36.8390, 10.2380),
                LatLngPoint(36.8340, 10.2300),
                LatLngPoint(36.8280, 10.2200),
                LatLngPoint(36.8200, 10.2050),
                LatLngPoint(36.8120, 10.1920),
                LatLngPoint(36.8065, 10.1815),
                LatLngPoint(36.8005, 10.1750)
            ),
            stops = listOf(
                RouteStop("Berges du Lac", 36.8390, 10.2380),
                RouteStop("Charguia", 36.8280, 10.2200),
                RouteStop("Bab Bhar", 36.8065, 10.1815),
                RouteStop("Centre-ville", 36.8005, 10.1750)
            )
        ),
        TaxiRoute(
            id = "tunis_ariana_centre",
            cityId = "tunis",
            regionId = "tunis_ariana",
            name = "Ariana ↔ Centre",
            description = "Ariana Ville → Tunis Centre",
            path = listOf(
                LatLngPoint(36.8620, 10.1950),
                LatLngPoint(36.8500, 10.1900),
                LatLngPoint(36.8350, 10.1850),
                LatLngPoint(36.8200, 10.1820),
                LatLngPoint(36.8065, 10.1815)
            ),
            stops = listOf(
                RouteStop("Ariana", 36.8620, 10.1950),
                RouteStop("La Manouba Rd", 36.8350, 10.1850),
                RouteStop("Centre Tunis", 36.8065, 10.1815)
            )
        ),
        TaxiRoute(
            id = "tunis_marsa_lac",
            cityId = "tunis",
            regionId = "tunis_ariana",
            name = "La Marsa ↔ Lac",
            description = "La Marsa → Les Berges du Lac",
            path = listOf(
                LatLngPoint(36.8780, 10.3250),
                LatLngPoint(36.8650, 10.3000),
                LatLngPoint(36.8500, 10.2700),
                LatLngPoint(36.8400, 10.2500),
                LatLngPoint(36.8390, 10.2380)
            ),
            stops = listOf(
                RouteStop("La Marsa", 36.8780, 10.3250),
                RouteStop("Carthage", 36.8500, 10.2700),
                RouteStop("Lac", 36.8390, 10.2380)
            )
        ),
        TaxiRoute(
            id = "sfax_centre_medina",
            cityId = "sfax",
            name = "Centre ↔ Médina",
            description = "Sfax Centre → Médina",
            path = listOf(
                LatLngPoint(34.7470, 10.7660),
                LatLngPoint(34.7420, 10.7600),
                LatLngPoint(34.7380, 10.7550)
            ),
            stops = listOf(
                RouteStop("Centre Sfax", 34.7470, 10.7660),
                RouteStop("Médina", 34.7380, 10.7550)
            )
        )
    )

    fun byCity(cityId: String): List<TaxiRoute> =
        all.filter { it.cityId == cityId }

    fun byId(id: String): TaxiRoute? =
        all.firstOrNull { it.id == id }

    /**
     * Lignes de la ville, triées par proximité du GPS usager
     * (distance minimale au tracé).
     */
    fun nearbyInCity(
        cityId: String,
        userLat: Double,
        userLng: Double,
        maxDistanceMeters: Float = 8_000f
    ): List<Pair<TaxiRoute, Float>> {
        return byCity(cityId).mapNotNull { route ->
            val dist = minDistanceToPath(userLat, userLng, route.path)
            if (dist <= maxDistanceMeters) route to dist else null
        }.sortedBy { it.second }
    }

    fun minDistanceToPath(
        lat: Double,
        lng: Double,
        path: List<LatLngPoint>
    ): Float {
        if (path.isEmpty()) return Float.MAX_VALUE
        var best = Float.MAX_VALUE
        for (p in path) {
            val d = FloatArray(1)
            Location.distanceBetween(lat, lng, p.lat, p.lng, d)
            if (d[0] < best) best = d[0]
        }
        return best
    }
}
