package com.taxigroupe.tn.ui.driver

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.location.LocationServices
import com.taxigroupe.tn.AppConfig
import com.taxigroupe.tn.R
import com.taxigroupe.tn.data.CityRouteStore
import com.taxigroupe.tn.data.DriverRepository
import com.taxigroupe.tn.data.model.TaxiRoute
import com.taxigroupe.tn.databinding.ActivityDriverMapBinding
import com.taxigroupe.tn.location.DriverLocationService
import com.taxigroupe.tn.map.LeafletMapController
import kotlinx.coroutines.launch

class DriverMapActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDriverMapBinding
    private lateinit var store: CityRouteStore
    private lateinit var leaflet: LeafletMapController
    private val repository = DriverRepository()
    private var online = false
    private var cityRoutes: List<TaxiRoute> = emptyList()
    private var cityId: String = "tunis"
    private var cityName: String = "Tunis"

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            if (online) startLocationService()
            resolveCityRoutes()
        } else {
            Toast.makeText(this, R.string.permission_denied, Toast.LENGTH_LONG).show()
            setOnlineUi(false)
            if (AppConfig.DEMO_MODE) loadDemoCityRoutes()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDriverMapBinding.inflate(layoutInflater)
        setContentView(binding.root)
        store = CityRouteStore.get(this)
        leaflet = LeafletMapController(binding.map)
        leaflet.setup()

        binding.switchOnline.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) goOnline() else goOffline()
        }
        ensurePermissions()
    }

    private fun loadDemoCityRoutes() {
        val city = store.getCities().firstOrNull { it.id == "tunis" }
            ?: store.getCities().firstOrNull()
        if (city == null) {
            binding.cityText.text = getString(R.string.unknown_city)
            cityRoutes = emptyList()
            setupRouteSpinner()
            return
        }
        cityId = city.id
        cityName = city.name
        cityRoutes = store.getRoutes(city.id)
        binding.cityText.text = getString(R.string.current_city, city.name)
        leaflet.whenReady {
            leaflet.showCity(city)
            setupRouteSpinner()
            drawSelectedRoute()
        }
    }

    private fun resolveCityRoutes() {
        if (AppConfig.DEMO_MODE) {
            loadDemoCityRoutes()
            return
        }
        if (!hasLocationPermission()) return
        val fused = LocationServices.getFusedLocationProviderClient(this)
        try {
            fused.lastLocation.addOnSuccessListener { location ->
                val lat = location?.latitude ?: 36.8065
                val lng = location?.longitude ?: 10.1815
                val city = store.resolveCity(lat, lng)
                if (city == null) {
                    binding.cityText.text = getString(R.string.unknown_city)
                    cityRoutes = emptyList()
                    setupRouteSpinner()
                    return@addOnSuccessListener
                }
                cityId = city.id
                cityName = city.name
                cityRoutes = store.getRoutes(city.id)
                binding.cityText.text = getString(R.string.current_city, city.name)
                leaflet.whenReady {
                    leaflet.showCity(city)
                    setupRouteSpinner()
                    drawSelectedRoute()
                }
            }
        } catch (_: SecurityException) {
        }
    }

    private fun setupRouteSpinner() {
        val labels = if (cityRoutes.isEmpty()) {
            listOf(getString(R.string.no_routes_nearby))
        } else {
            cityRoutes.map { it.name }
        }
        binding.routeSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            labels
        )
        binding.routeSpinner.setOnItemSelectedListener(
            object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: android.widget.AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long
                ) {
                    drawSelectedRoute()
                }

                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            }
        )
    }

    private fun selectedRoute(): TaxiRoute? =
        cityRoutes.getOrNull(binding.routeSpinner.selectedItemPosition)

    private fun drawSelectedRoute() {
        val route = selectedRoute() ?: return
        leaflet.showRoutes(listOf(route))
        val mid = route.path.getOrNull(route.path.size / 2)
        if (mid != null) leaflet.showUser(mid.lat, mid.lng)
    }

    private fun goOnline() {
        val route = selectedRoute()
        if (route == null) {
            Toast.makeText(this, R.string.select_route_first, Toast.LENGTH_LONG).show()
            setOnlineUi(false)
            return
        }
        if (!hasLocationPermission() && !AppConfig.DEMO_MODE) {
            setOnlineUi(false)
            ensurePermissions()
            return
        }
        online = true
        setOnlineUi(true)
        startLocationService()
        drawSelectedRoute()
    }

    private fun goOffline() {
        online = false
        setOnlineUi(false)
        ContextCompat.startForegroundService(
            this,
            Intent(this, DriverLocationService::class.java).apply {
                action = DriverLocationService.ACTION_STOP
            }
        )
        lifecycleScope.launch {
            runCatching { repository.setOffline() }
        }
    }

    private fun setOnlineUi(isOnline: Boolean) {
        binding.switchOnline.isChecked = isOnline
        binding.statusText.text = if (isOnline) {
            getString(R.string.status_online)
        } else {
            getString(R.string.status_offline)
        }
        binding.routeSpinner.isEnabled = !isOnline
    }

    private fun startLocationService() {
        val route = selectedRoute() ?: return
        ContextCompat.startForegroundService(
            this,
            Intent(this, DriverLocationService::class.java).apply {
                putExtra(DriverLocationService.EXTRA_ROUTE_ID, route.id)
                putExtra(DriverLocationService.EXTRA_ROUTE_NAME, route.name)
                putExtra(DriverLocationService.EXTRA_CITY_ID, cityId)
                putExtra(DriverLocationService.EXTRA_CITY_NAME, cityName)
            }
        )
        if (AppConfig.DEMO_MODE) {
            val point = route.path.getOrNull(route.path.size / 2) ?: return
            lifecycleScope.launch {
                repository.publishLocation(
                    lat = point.lat,
                    lng = point.lng,
                    cityId = cityId,
                    cityName = cityName,
                    online = true,
                    routeId = route.id,
                    routeName = route.name
                )
            }
        }
    }

    private fun ensurePermissions() {
        val needed = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed += Manifest.permission.POST_NOTIFICATIONS
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) resolveCityRoutes()
        else permissionLauncher.launch(missing.toTypedArray())
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
}
