package com.taxigroupe.tn.map

import android.annotation.SuppressLint
import android.net.http.SslError
import android.webkit.SslErrorHandler
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.taxigroupe.tn.AppConfig
import com.taxigroupe.tn.data.model.City
import com.taxigroupe.tn.data.model.Driver
import com.taxigroupe.tn.data.model.LatLngPoint
import com.taxigroupe.tn.data.model.Region
import com.taxigroupe.tn.data.model.TaxiRoute
import org.json.JSONArray
import org.json.JSONObject

/**
 * Carte OpenStreetMap gratuite (Leaflet) — sans clé Google / sans carte bancaire.
 */
class LeafletMapController(private val webView: WebView) {

    private var ready = false
    private var pending: (() -> Unit)? = null

    @SuppressLint("SetJavaScriptEnabled")
    fun setup() {
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.cacheMode = WebSettings.LOAD_DEFAULT
        webView.settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        webView.settings.userAgentString =
            webView.settings.userAgentString + " TaxiGroupeTN/1.0"
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                ready = true
                pending?.invoke()
                pending = null
            }

            @SuppressLint("WebViewClientOnReceivedSslError")
            override fun onReceivedSslError(
                view: WebView?,
                handler: SslErrorHandler?,
                error: SslError?
            ) {
                if (AppConfig.DEMO_MODE) handler?.proceed() else handler?.cancel()
            }
        }
        webView.clearCache(true)
        webView.loadUrl("file:///android_asset/map/city_map_corridor.html?v=zoom-line1")
    }

    fun whenReady(block: () -> Unit) {
        if (ready) block() else pending = block
    }

    fun focusUser(lat: Double, lng: Double, zoom: Int = 14) {
        eval("TaxiMap.focusUser($lat, $lng, $zoom);")
    }

    fun showCity(city: City) {
        val json = JSONObject()
            .put("id", city.id)
            .put("name", city.name)
            .put("minLat", city.minLat)
            .put("maxLat", city.maxLat)
            .put("minLng", city.minLng)
            .put("maxLng", city.maxLng)
        eval("TaxiMap.setCity($json);")
    }

    fun showRegion(region: Region) {
        val rings = region.rings().ifEmpty {
            listOf(
                listOf(
                    LatLngPoint(region.minLat, region.minLng),
                    LatLngPoint(region.minLat, region.maxLng),
                    LatLngPoint(region.maxLat, region.maxLng),
                    LatLngPoint(region.maxLat, region.minLng)
                )
            )
        }
        val polygons = JSONArray()
        rings.forEach { ring ->
            val arr = JSONArray()
            ring.forEach { p -> arr.put(JSONArray().put(p.lat).put(p.lng)) }
            polygons.put(arr)
        }
        val json = JSONObject()
            .put("id", region.id)
            .put("name", region.name)
            .put("minLat", region.minLat)
            .put("maxLat", region.maxLat)
            .put("minLng", region.minLng)
            .put("maxLng", region.maxLng)
            .put("polygons", polygons)
            .put("polygon", polygons.optJSONArray(0) ?: JSONArray())
        eval("TaxiMap.setRegion($json);")
    }

    fun showRoutes(routes: List<TaxiRoute>, fit: Boolean = false) {
        val arr = JSONArray()
        routes.forEach { route ->
            val path = JSONArray()
            route.path.forEach { p ->
                path.put(JSONObject().put("lat", p.lat).put("lng", p.lng))
            }
            arr.put(
                JSONObject()
                    .put("id", route.id)
                    .put("name", route.name)
                    .put("path", path)
            )
        }
        eval("TaxiMap.setRoutes($arr, {fit: ${if (fit) "true" else "false"}});")
    }

    fun showUser(lat: Double, lng: Double) {
        eval("TaxiMap.setUser($lat, $lng);")
    }

    fun showTaxis(drivers: List<Driver>) {
        val arr = JSONArray()
        drivers.forEach { d ->
            arr.put(
                JSONObject()
                    .put("id", d.id)
                    .put("name", d.name)
                    .put("routeName", d.routeName)
                    .put("lat", d.lat)
                    .put("lng", d.lng)
            )
        }
        eval("TaxiMap.setTaxis($arr);")
    }

    private fun eval(script: String) {
        webView.post {
            webView.evaluateJavascript(script, null)
        }
    }
}
