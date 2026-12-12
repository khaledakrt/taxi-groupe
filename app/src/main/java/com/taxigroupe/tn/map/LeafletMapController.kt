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

            /**
             * Les AVD ont souvent un magasin de certificats incomplet → tuiles HTTPS en échec.
             * En démo on continue pour afficher les rues ; en prod préférer un device réel.
             */
            @SuppressLint("WebViewClientOnReceivedSslError")
            override fun onReceivedSslError(
                view: WebView?,
                handler: SslErrorHandler?,
                error: SslError?
            ) {
                if (AppConfig.DEMO_MODE) handler?.proceed() else handler?.cancel()
            }
        }
        webView.loadUrl("file:///android_asset/map/city_map.html")
    }

    fun whenReady(block: () -> Unit) {
        if (ready) block() else pending = block
    }

    fun showCity(city: City) {
        showBounds(city.id, city.name, city.minLat, city.maxLat, city.minLng, city.maxLng)
    }

    fun showRegion(region: Region) {
        showBounds(
            region.id,
            region.name,
            region.minLat,
            region.maxLat,
            region.minLng,
            region.maxLng
        )
    }

    private fun showBounds(
        id: String,
        name: String,
        minLat: Double,
        maxLat: Double,
        minLng: Double,
        maxLng: Double
    ) {
        val json = JSONObject()
            .put("id", id)
            .put("name", name)
            .put("minLat", minLat)
            .put("maxLat", maxLat)
            .put("minLng", minLng)
            .put("maxLng", maxLng)
        eval("TaxiMap.setCity($json);")
    }

    fun showRoutes(routes: List<TaxiRoute>) {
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
        eval("TaxiMap.setRoutes($arr);")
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
