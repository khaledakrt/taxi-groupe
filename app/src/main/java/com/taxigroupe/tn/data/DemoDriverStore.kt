package com.taxigroupe.tn.data

import com.google.firebase.Timestamp
import com.taxigroupe.tn.data.model.Driver
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map

/**
 * Mode démo local (sans Firebase).
 */
object DemoDriverStore {
    private val drivers = MutableStateFlow<Map<String, Driver>>(emptyMap())

    fun observe(
        cityId: String,
        regionId: String? = null,
        routeId: String? = null
    ): Flow<List<Driver>> =
        drivers.asStateFlow().map { map ->
            map.values.filter { driver ->
                driver.online &&
                    driver.cityId == cityId &&
                    (regionId.isNullOrBlank() || driver.regionId == regionId) &&
                    (routeId.isNullOrBlank() || driver.routeId == routeId)
            }
        }

    fun upsert(driver: Driver) {
        drivers.value = drivers.value + (driver.id to driver.copy(updatedAt = Timestamp.now()))
    }

    fun setOffline(driverId: String) {
        val current = drivers.value[driverId] ?: return
        drivers.value = drivers.value + (driverId to current.copy(online = false, updatedAt = Timestamp.now()))
    }

    fun snapshot(): Map<String, Driver> = drivers.value

    fun seedIfEmpty() {
        if (drivers.value.isNotEmpty()) return
        drivers.value = mapOf(
            "demo-1" to Driver(
                id = "demo-1",
                name = "Taxi Groupe Lac",
                phone = "20000001",
                lat = 36.8320,
                lng = 10.2330,
                cityId = "tunis",
                cityName = "Tunis",
                regionId = "tunis_ariana",
                regionName = "Tunis · Ariana",
                routeId = "tunis_lac_centre",
                routeName = "Lac ↔ Centre-ville",
                online = true,
                seatsAvailable = 3,
                updatedAt = Timestamp.now()
            ),
            "demo-2" to Driver(
                id = "demo-2",
                name = "Taxi Groupe Centre",
                phone = "20000002",
                lat = 36.8065,
                lng = 10.1815,
                cityId = "tunis",
                cityName = "Tunis",
                regionId = "tunis_ariana",
                regionName = "Tunis · Ariana",
                routeId = "tunis_lac_centre",
                routeName = "Lac ↔ Centre-ville",
                online = true,
                seatsAvailable = 5,
                updatedAt = Timestamp.now()
            ),
            "demo-3" to Driver(
                id = "demo-3",
                name = "Taxi Groupe Ariana",
                phone = "20000003",
                lat = 36.8500,
                lng = 10.1900,
                cityId = "tunis",
                cityName = "Tunis",
                regionId = "tunis_ariana",
                regionName = "Tunis · Ariana",
                routeId = "tunis_ariana_centre",
                routeName = "Ariana ↔ Centre",
                online = true,
                seatsAvailable = 4,
                updatedAt = Timestamp.now()
            ),
            "demo-4" to Driver(
                id = "demo-4",
                name = "Taxi Groupe Marsa",
                phone = "20000004",
                lat = 36.8650,
                lng = 10.3000,
                cityId = "tunis",
                cityName = "Tunis",
                regionId = "tunis_ariana",
                regionName = "Tunis · Ariana",
                routeId = "tunis_marsa_lac",
                routeName = "La Marsa ↔ Lac",
                online = true,
                seatsAvailable = 2,
                updatedAt = Timestamp.now()
            )
        )
    }
}
