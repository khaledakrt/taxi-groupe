package com.taxigroupe.tn.data

import android.content.Context
import com.taxigroupe.tn.AppConfig
import com.taxigroupe.tn.data.model.City
import com.taxigroupe.tn.data.model.LatLngPoint
import com.taxigroupe.tn.data.model.Region
import com.taxigroupe.tn.data.model.RouteStop
import com.taxigroupe.tn.data.model.TaxiRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Source dynamique des villes / régions / lignes.
 * L'usager ne voit que sa région GPS (carte + taxis + lignes).
 */
class CityRouteStore private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    init {
        if (prefs.getInt(KEY_VERSION, 0) < STORE_VERSION || !prefs.contains(KEY_CITIES)) {
            seedFromCatalogAsset()
            prefs.edit().putInt(KEY_VERSION, STORE_VERSION).apply()
        }
    }

    /** Tire le catalogue admin (villes / zones / lignes) depuis le serveur. */
    suspend fun refreshFromApi(): Boolean = withContext(Dispatchers.IO) {
        try {
            val conn = (URL(AppConfig.API_BASE_URL + "/catalog").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 12_000
            }
            if (conn.responseCode !in 200..299) return@withContext false
            val raw = conn.inputStream.bufferedReader().use { it.readText() }
            applyCatalogJson(JSONObject(raw))
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun applyCatalogJson(root: JSONObject) {
        val citiesIn = root.optJSONArray("cities") ?: JSONArray()
        val regionsIn = root.optJSONArray("regions") ?: JSONArray()
        val routesIn = root.optJSONArray("routes") ?: JSONArray()
        if (citiesIn.length() == 0 && routesIn.length() == 0) return

        val cities = JSONArray()
        for (i in 0 until citiesIn.length()) cities.put(citiesIn.getJSONObject(i))
        val regions = JSONArray()
        for (i in 0 until regionsIn.length()) regions.put(regionsIn.getJSONObject(i))
        val routes = JSONArray()
        for (i in 0 until routesIn.length()) {
            routes.put(normalizeRouteJson(routesIn.getJSONObject(i)))
        }
        prefs.edit()
            .putString(KEY_CITIES, cities.toString())
            .putString(KEY_REGIONS, regions.toString())
            .putString(KEY_ROUTES, routes.toString())
            .putInt(KEY_VERSION, STORE_VERSION)
            .apply()
    }

    fun getCities(onlyEnabled: Boolean = true): List<City> {
        val arr = JSONArray(prefs.getString(KEY_CITIES, "[]"))
        val list = mutableListOf<City>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val enabled = o.optBoolean("enabled", true)
            if (onlyEnabled && !enabled) continue
            list += parseCity(o)
        }
        return list
    }

    fun getAllCityRecords(): List<CityRecord> {
        val arr = JSONArray(prefs.getString(KEY_CITIES, "[]"))
        val list = mutableListOf<CityRecord>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            list += CityRecord(city = parseCity(o), enabled = o.optBoolean("enabled", true))
        }
        return list
    }

    fun resolveCity(lat: Double, lng: Double): City? =
        getCities(onlyEnabled = true).firstOrNull { it.contains(lat, lng) }

    fun getRegions(cityId: String? = null, onlyEnabled: Boolean = true): List<Region> {
        val arr = JSONArray(prefs.getString(KEY_REGIONS, "[]"))
        val list = mutableListOf<Region>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val enabled = o.optBoolean("enabled", true)
            if (onlyEnabled && !enabled) continue
            val region = parseRegion(o)
            if (cityId != null && region.cityId != cityId) continue
            list += region
        }
        return list
    }

    fun getRegion(id: String): Region? =
        getRegions(onlyEnabled = false).firstOrNull { it.id == id }

    /** Région GPS : d'abord les régions, sinon fallback ville entière si aucune région définie. */
    fun resolveRegion(lat: Double, lng: Double): Region? {
        val hit = getRegions(onlyEnabled = true).firstOrNull { it.contains(lat, lng) }
        if (hit != null) return hit
        val city = resolveCity(lat, lng) ?: return null
        val regions = getRegions(cityId = city.id, onlyEnabled = true)
        if (regions.isNotEmpty()) return null
        return Region(
            id = city.id,
            cityId = city.id,
            name = city.name,
            minLat = city.minLat,
            maxLat = city.maxLat,
            minLng = city.minLng,
            maxLng = city.maxLng,
            enabled = true
        )
    }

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

    /** Lignes de la région (regionId) + lignes dont le tracé traverse la région. */
    fun getRoutesForRegion(region: Region): List<TaxiRoute> {
        return getAllRoutes()
            .filter { it.cityId == region.cityId }
            .filter { route ->
                route.regionId == region.id ||
                    route.path.any { region.contains(it.lat, it.lng) }
            }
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
        maxDistanceMeters: Float = 8_000f,
        regionId: String? = null
    ): List<Pair<TaxiRoute, Float>> {
        val region = regionId?.let { getRegion(it) }
        val base = if (region != null) getRoutesForRegion(region) else getRoutes(cityId)
        return base.mapNotNull { route ->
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

    fun addRegion(region: Region) {
        val arr = JSONArray(prefs.getString(KEY_REGIONS, "[]"))
        for (i in 0 until arr.length()) {
            if (arr.getJSONObject(i).getString("id") == region.id) {
                throw IllegalArgumentException("Région déjà existante: ${region.id}")
            }
        }
        arr.put(regionToJson(region))
        prefs.edit().putString(KEY_REGIONS, arr.toString()).apply()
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
            val regionsIn = root.optJSONArray("regions") ?: JSONArray()
            val cities = JSONArray()
            for (i in 0 until citiesIn.length()) {
                cities.put(citiesIn.getJSONObject(i))
            }
            val regions = JSONArray()
            for (i in 0 until regionsIn.length()) {
                regions.put(regionsIn.getJSONObject(i))
            }
            val routes = JSONArray()
            for (i in 0 until routesIn.length()) {
                routes.put(normalizeRouteJson(routesIn.getJSONObject(i)))
            }
            prefs.edit()
                .putString(KEY_CITIES, cities.toString())
                .putString(KEY_REGIONS, regions.toString())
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
            val regions = JSONArray()
            fallbackRegions().forEach { regions.put(regionToJson(it)) }
            val routes = JSONArray()
            RouteCatalog.all.filter { it.cityId == "tunis" }.forEach {
                routes.put(routeToJson(it))
            }
            prefs.edit()
                .putString(KEY_CITIES, cities.toString())
                .putString(KEY_REGIONS, regions.toString())
                .putString(KEY_ROUTES, routes.toString())
                .apply()
        }
    }

    private fun fallbackRegions(): List<Region> = TunisRegionPolygons.all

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
            .put("regionId", o.optString("regionId", ""))
            .put("name", o.getString("name"))
            .put("description", o.optString("description"))
            .put("path", pathOut)
            .put("stops", o.optJSONArray("stops") ?: JSONArray())
    }

    private fun parseCity(o: JSONObject): City = City(
        id = o.getString("id"),
        name = o.getString("name"),
        minLat = o.getDouble("minLat"),
        maxLat = o.getDouble("maxLat"),
        minLng = o.getDouble("minLng"),
        maxLng = o.getDouble("maxLng")
    )

    private fun parseRegion(o: JSONObject): Region {
        val rings = mutableListOf<List<LatLngPoint>>()
        val polygonsArr = o.optJSONArray("polygons")
        if (polygonsArr != null) {
            for (i in 0 until polygonsArr.length()) {
                val ring = parseLatLngList(polygonsArr.optJSONArray(i))
                if (ring.size >= 3) rings += ring
            }
        }
        if (rings.isEmpty()) {
            val single = parseLatLngList(o.optJSONArray("polygon"))
            if (single.size >= 3) rings += single
        }
        return if (rings.isNotEmpty()) {
            Region.fromPolygons(
                id = o.getString("id"),
                cityId = o.getString("cityId"),
                name = o.getString("name"),
                rings = rings,
                enabled = o.optBoolean("enabled", true)
            )
        } else {
            Region(
                id = o.getString("id"),
                cityId = o.getString("cityId"),
                name = o.getString("name"),
                minLat = o.getDouble("minLat"),
                maxLat = o.getDouble("maxLat"),
                minLng = o.getDouble("minLng"),
                maxLng = o.getDouble("maxLng"),
                enabled = o.optBoolean("enabled", true)
            )
        }
    }

    private fun parseLatLngList(arr: JSONArray?): List<LatLngPoint> {
        if (arr == null) return emptyList()
        val out = mutableListOf<LatLngPoint>()
        for (i in 0 until arr.length()) {
            val item = arr.get(i)
            when (item) {
                is JSONArray -> if (item.length() >= 2) {
                    out += LatLngPoint(item.getDouble(0), item.getDouble(1))
                }
                is JSONObject -> out += LatLngPoint(item.getDouble("lat"), item.getDouble("lng"))
            }
        }
        return out
    }

    private fun regionToJson(region: Region): JSONObject {
        val rings = region.rings()
        val poly = JSONArray()
        (rings.firstOrNull() ?: emptyList()).forEach { p ->
            poly.put(JSONArray().put(p.lat).put(p.lng))
        }
        val polygons = JSONArray()
        rings.forEach { ring ->
            val arr = JSONArray()
            ring.forEach { p -> arr.put(JSONArray().put(p.lat).put(p.lng)) }
            polygons.put(arr)
        }
        return JSONObject()
            .put("id", region.id)
            .put("cityId", region.cityId)
            .put("name", region.name)
            .put("minLat", region.minLat)
            .put("maxLat", region.maxLat)
            .put("minLng", region.minLng)
            .put("maxLng", region.maxLng)
            .put("polygon", poly)
            .put("polygons", polygons)
            .put("enabled", region.enabled)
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
            regionId = o.optString("regionId", ""),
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
            .put("regionId", route.regionId)
            .put("name", route.name)
            .put("description", route.description)
            .put("path", path)
            .put("stops", stops)
    }

    data class CityRecord(val city: City, val enabled: Boolean)

    companion object {
        private const val PREFS = "city_route_store"
        private const val KEY_CITIES = "cities"
        private const val KEY_REGIONS = "regions"
        private const val KEY_ROUTES = "routes"
        private const val KEY_VERSION = "version"
        private const val STORE_VERSION = 7

        @Volatile
        private var instance: CityRouteStore? = null

        fun get(context: Context): CityRouteStore =
            instance ?: synchronized(this) {
                instance ?: CityRouteStore(context).also { instance = it }
            }
    }
}
