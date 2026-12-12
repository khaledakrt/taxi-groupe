package com.taxigroupe.tn.data.model

/**
 * Zone opérationnelle à l'intérieur d'une ville.
 * L'usager ne voit que sa région GPS (carte + taxis + lignes).
 */
data class Region(
    val id: String,
    val cityId: String,
    val name: String,
    val minLat: Double,
    val maxLat: Double,
    val minLng: Double,
    val maxLng: Double,
    val enabled: Boolean = true
) {
    fun contains(lat: Double, lng: Double): Boolean =
        lat in minLat..maxLat && lng in minLng..maxLng
}
