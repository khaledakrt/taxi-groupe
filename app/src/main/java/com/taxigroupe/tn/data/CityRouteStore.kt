package com.taxigroupe.tn.data

import android.content.Context
import com.taxigroupe.tn.data.model.City
import com.taxigroupe.tn.data.model.LatLngPoint
import com.taxigroupe.tn.data.model.RouteStop
import com.taxigroupe.tn.data.model.TaxiRoute
import org.json.JSONArray
import org.json.JSONObject

/**
 * Source dynamique des villes ouvertes + lignes.
 * L'admin peut ajouter des villes/lignes au fil du temps.
 * Persistance locale (SharedPreferences) — prête à migrer vers Firestore.
 */
class CityRouteStore private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    init {
        // v2 : charge catalog.json (export admin web)
        if (prefs.getInt(KEY_VERSION, 0) < STORE_VERSION || !prefs.contains(KEY_CITIES)) {
            seedFromCatalogAsset()
            prefs.edit().putInt(KEY_VERSION, STORE_VERSION).apply()
        }
    }

    fun getCities(onlyEnabled: Boolean = true): List<City> {
        val arr = JSONArray(prefs.getString(KEY_CITIES, "[]"))
        val list = mutableListOf<City>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val enabled = o.optBoolean("enabled", true)
            if (onlyEnabled && !enabled) continue
            list += City(
                id = o.getString("id"),
                name = o.getString("name"),
                minLat = o.getDouble("minLat"),
                maxLat = o.getDouble("maxLat"),
                minLng = o.getDouble("minLng"),
                maxLng = o.getDouble("maxLng")
            )
        }
        return list
    }

    fun getAllCityRecords(): List<CityRecord> {
        val arr = JSONArray(prefs.getString(KEY_CITIES, "[]"))
        val list = mutableListOf<CityRecord>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            list += CityRecord(
                city = City(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    minLat = o.getDouble("minLat"),
                    maxLat = o.getDouble("maxLat"),
                    minLng = o.getDouble("minLng"),
                    maxLng = o.getDouble("maxLng")
                ),
                enabled = o.optBoolean("enabled", true)
            )
        }
        return list
    }

    fun resolveCity(lat: Double, lng: Double): City? =
        getCities(onlyEnabled = true).firstOrNull { it.contains(lat, lng) }

    fun getRoutes(cityId: String): List<TaxiRoute> {
        val arr = JSONArray(prefs.getString(KEY_ROUTES, "[]"))
        val list = mutableListOf<TaxiRoute>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.getString("cityId") != cityId) continue
            list += parseRoute(o)
        }
        return list
    }

    fun getAllRoutes(): List<TaxiRoute> {
        val arr = JSONArray(prefs.getString(KEY_ROUTES, "[]"))
        val list = mutableListOf<TaxiRoute>()
        for (i in 0 until arr.length()) {
            list += parseRoute(arr.getJSONObject(i))
        }
        return list
    }

    fun getRoute(id: String): TaxiRoute? =
        getAllRoutes().firstOrNull { it.id == id }

    fun nearbyRoutes(
        cityId: String,
        userLat: Double,
        userLng: Double,
        maxDistanceMeters: Float = 8_000f
    ): List<Pair<TaxiRoute, Float>> {
        return getRoutes(cityId).mapNotNull { route ->
            val dist = RouteCatalog.minDistanceToPath(userLat, userLng, route.path)
            if (dist <= maxDistanceMeters) route to dist else null
        }.sortedBy { it.second }
    }

    fun addCity(
        id: String,
        name: String,
        minLat: Double,
        maxLat: Double,
        minLng: Double,
        maxLng: Double,
        enabled: Boolean = true
    ) {
        val arr = JSONArray(prefs.getString(KEY_CITIES, "[]"))
        for (i in 0 until arr.length()) {
            if (arr.getJSONObject(i).getString("id") == id) {
                throw IllegalArgumentException("Ville déjà existante: $id")
            }
        }
        arr.put(
            JSONObject()
                .put("id", id)
                .put("name", name)
                .put("minLat", minLat)
                .put("maxLat", maxLat)
                .put("minLng", minLng)
                .put("maxLng", maxLng)
                .put("enabled", enabled)
        )
        prefs.edit().putString(KEY_CITIES, arr.toString()).apply()
    }

    fun setCityEnabled(cityId: String, enabled: Boolean) {
        val arr = JSONArray(prefs.getString(KEY_CITIES, "[]"))
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.getString("id") == cityId) {
                o.put("enabled", enabled)
            }
        }
        prefs.edit().putString(KEY_CITIES, arr.toString()).apply()
    }

    fun addRoute(route: TaxiRoute) {
        val arr = JSONArray(prefs.getString(KEY_ROUTES, "[]"))
        for (i in 0 until arr.length()) {
            if (arr.getJSONObject(i).getString("id") == route.id) {
                throw IllegalArgumentException("Ligne déjà existante: ${route.id}")
            }
        }
        arr.put(routeToJson(route))
        prefs.edit().putString(KEY_ROUTES, arr.toString()).apply()
    }

    fun deleteRoute(routeId: String) {
        val arr = JSONArray(prefs.getString(KEY_ROUTES, "[]"))
        val next = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.getString("id") != routeId) next.put(o)
        }
        prefs.edit().putString(KEY_ROUTES, next.toString()).apply()
    }

    private fun seedFromCatalogAsset() {
        try {
            val raw = appContext.assets.open("catalog.json").bufferedReader().use { it.readText() }
            val root = JSONObject(raw)
            val citiesIn = root.getJSONArray("cities")
            val routesIn = root.getJSONArray("routes")
            val cities = JSONArray()
            for (i in 0 until citiesIn.length()) {
                cities.put(citiesIn.getJSONObject(i))
            }
            val routes = JSONArray()
            for (i in 0 until routesIn.length()) {
                routes.put(normalizeRouteJson(routesIn.getJSONObject(i)))
            }
            prefs.edit()
                .putString(KEY_CITIES, cities.toString())
                .putString(KEY_ROUTES, routes.toString())
                .apply()
        } catch (_: Exception) {
            val cities = JSONArray().put(
                JSONObject()
                    .put("id", "tunis")
                    .put("name", "Tunis")
                    .put("minLat", 36.72)
                    .put("maxLat", 36.92)
                    .put("minLng", 10.05)
                    .put("maxLng", 10.34)
                    .put("enabled", true)
            )
            val routes = JSONArray()
            RouteCatalog.all.filter { it.cityId == "tunis" }.forEach {
                routes.put(routeToJson(it))
            }
            prefs.edit()
                .putString(KEY_CITIES, cities.toString())
                .putString(KEY_ROUTES, routes.toString())
                .apply()
        }
    }

    /** Accepte path: [[lat,lng],...] (admin web) ou [{lat,lng},...] */
    private fun normalizeRouteJson(o: JSONObject): JSONObject {
        val pathIn = o.getJSONArray("path")
        val pathOut = JSONArray()
        for (i in 0 until pathIn.length()) {
            val item = pathIn.get(i)
            if (item is JSONArray && item.length() >= 2) {
                pathOut.put(
                    JSONObject().put("lat", item.getDouble(0)).put("lng", item.getDouble(1))
                )
            } else if (item is JSONObject) {
                pathOut.put(item)
            }
        }
        return JSONObject()
            .put("id", o.getString("id"))
            .put("cityId", o.getString("cityId"))
            .put("name", o.getString("name"))
            .put("description", o.optString("description"))
            .put("path", pathOut)
            .put("stops", o.optJSONArray("stops") ?: JSONArray())
    }

    private fun parseRoute(o: JSONObject): TaxiRoute {
        val pathArr = o.getJSONArray("path")
        val path = mutableListOf<LatLngPoint>()
        for (i in 0 until pathArr.length()) {
            val item = pathArr.get(i)
            if (item is JSONArray && item.length() >= 2) {
                path += LatLngPoint(item.getDouble(0), item.getDouble(1))
            } else {
                val p = pathArr.getJSONObject(i)
                path += LatLngPoint(p.getDouble("lat"), p.getDouble("lng"))
            }
        }
        val stopsArr = o.optJSONArray("stops") ?: JSONArray()
        val stops = mutableListOf<RouteStop>()
        for (i in 0 until stopsArr.length()) {
            val s = stopsArr.getJSONObject(i)
            stops += RouteStop(s.getString("name"), s.getDouble("lat"), s.getDouble("lng"))
        }
        return TaxiRoute(
            id = o.getString("id"),
            cityId = o.getString("cityId"),
            name = o.getString("name"),
            description = o.optString("description"),
            path = path,
            stops = stops
        )
    }

    private fun routeToJson(route: TaxiRoute): JSONObject {
        val path = JSONArray()
        route.path.forEach {
            path.put(JSONObject().put("lat", it.lat).put("lng", it.lng))
        }
        val stops = JSONArray()
        route.stops.forEach {
            stops.put(
                JSONObject()
                    .put("name", it.name)
                    .put("lat", it.lat)
                    .put("lng", it.lng)
            )
        }
        return JSONObject()
            .put("id", route.id)
            .put("cityId", route.cityId)
            .put("name", route.name)
            .put("description", route.description)
            .put("path", path)
            .put("stops", stops)
    }

    data class CityRecord(val city: City, val enabled: Boolean)

    companion object {
        private const val PREFS = "city_route_store"
        private const val KEY_CITIES = "cities"
        private const val KEY_ROUTES = "routes"
        private const val KEY_VERSION = "version"
        private const val STORE_VERSION = 3

        @Volatile
        private var instance: CityRouteStore? = null

        fun get(context: Context): CityRouteStore =
            instance ?: synchronized(this) {
                instance ?: CityRouteStore(context).also { instance = it }
            }
    }
}
