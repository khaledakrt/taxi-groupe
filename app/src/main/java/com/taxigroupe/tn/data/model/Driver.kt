package com.taxigroupe.tn.data.model

import com.google.firebase.Timestamp

data class Driver(
    val id: String = "",
    val name: String = "",
    val phone: String = "",
    val lat: Double = 0.0,
    val lng: Double = 0.0,
    val cityId: String = "",
    val cityName: String = "",
    val regionId: String = "",
    val regionName: String = "",
    val routeId: String = "",
    val routeName: String = "",
    val online: Boolean = false,
    val seatsAvailable: Int = 0,
    val updatedAt: Timestamp? = null
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "name" to name,
        "phone" to phone,
        "lat" to lat,
        "lng" to lng,
        "cityId" to cityId,
        "cityName" to cityName,
        "regionId" to regionId,
        "regionName" to regionName,
        "routeId" to routeId,
        "routeName" to routeName,
        "online" to online,
        "seatsAvailable" to seatsAvailable,
        "updatedAt" to (updatedAt ?: Timestamp.now())
    )

    companion object {
        fun from(id: String, data: Map<String, Any?>): Driver = Driver(
            id = id,
            name = data["name"] as? String ?: "",
            phone = data["phone"] as? String ?: "",
            lat = (data["lat"] as? Number)?.toDouble() ?: 0.0,
            lng = (data["lng"] as? Number)?.toDouble() ?: 0.0,
            cityId = data["cityId"] as? String ?: "",
            cityName = data["cityName"] as? String ?: "",
            regionId = data["regionId"] as? String ?: "",
            regionName = data["regionName"] as? String ?: "",
            routeId = data["routeId"] as? String ?: "",
            routeName = data["routeName"] as? String ?: "",
            online = data["online"] as? Boolean ?: false,
            seatsAvailable = (data["seatsAvailable"] as? Number)?.toInt() ?: 0,
            updatedAt = data["updatedAt"] as? Timestamp
        )
    }
}
