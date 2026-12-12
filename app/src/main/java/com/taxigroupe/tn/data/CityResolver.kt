package com.taxigroupe.tn.data

import com.taxigroupe.tn.data.model.City

/**
 * Mapping lat/lng → ville tunisienne via bounding boxes (MVP).
 * Affiner plus tard avec des polygones GeoJSON.
 */
object CityResolver {

    val cities: List<City> = listOf(
        City("tunis", "Tunis", 36.72, 36.92, 10.05, 10.30),
        City("ariana", "Ariana", 36.82, 36.98, 10.10, 10.28),
        City("ben_arous", "Ben Arous", 36.60, 36.78, 10.15, 10.40),
        City("manouba", "Manouba", 36.75, 36.88, 9.95, 10.15),
        City("nabeul", "Nabeul", 36.35, 36.70, 10.50, 11.00),
        City("bizerte", "Bizerte", 37.15, 37.35, 9.70, 10.00),
        City("sousse", "Sousse", 35.75, 35.95, 10.50, 10.75),
        City("monastir", "Monastir", 35.70, 35.85, 10.70, 11.00),
        City("sfax", "Sfax", 34.65, 34.85, 10.65, 10.90),
        City("gabes", "Gabès", 33.80, 33.95, 10.05, 10.20),
        City("gafsa", "Gafsa", 34.35, 34.50, 8.70, 8.90),
        City("kairouan", "Kairouan", 35.60, 35.75, 10.00, 10.20),
        City("medinine", "Médenine", 33.25, 33.45, 10.40, 10.60),
        City("tozeur", "Tozeur", 33.85, 34.00, 8.05, 8.20)
    )

    fun resolve(lat: Double, lng: Double): City? =
        cities.firstOrNull { it.contains(lat, lng) }

    fun byId(id: String): City? =
        cities.firstOrNull { it.id == id }
}
