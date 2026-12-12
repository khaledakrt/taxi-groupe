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
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.location.LocationServices
import com.taxigroupe.tn.AppConfig
import com.taxigroupe.tn.R
import com.taxigroupe.tn.data.CityRouteStore
import com.taxigroupe.tn.data.DriverRepository
import com.taxigroupe.tn.data.SessionStore
import com.taxigroupe.tn.data.model.Region
import com.taxigroupe.tn.data.model.TaxiRoute
import com.taxigroupe.tn.databinding.ActivityDriverMapBinding
import com.taxigroupe.tn.location.DriverLocationService
import com.taxigroupe.tn.map.LeafletMapController
import com.taxigroupe.tn.ui.auth.LoginActivity
import kotlinx.coroutines.launch

class DriverMapActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDriverMapBinding
    private lateinit var store: CityRouteStore
    private lateinit var session: SessionStore
    private lateinit var leaflet: LeafletMapController
    private val repository = DriverRepository()
    private var online = false
    private var regionRoutes: List<TaxiRoute> = emptyList()
    private var cityId: String = "tunis"
    private var cityName: String = "Tunis"
    private var regionId: String = ""
    private var regionName: String = ""
    private var currentRegion: Region? = null
    private var driverLat = 36.8065
    private var driverLng = 10.1815

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            if (online) startLocationService()
            resolveRegionRoutes()
        } else {
            Toast.makeText(this, R.string.permission_denied, Toast.LENGTH_LONG).show()
            setOnlineUi(false)
            if (session.isDemo) loadDemoRegionRoutes()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDriverMapBinding.inflate(layoutInflater)
        setContentView(binding.root)
        store = CityRouteStore.get(this)
        lifecycleScope.launch { store.refreshFromApi() }
        session = SessionStore.get(this)
        session.syncRuntimeFlags()
        leaflet = LeafletMapController(binding.map)
        leaflet.setup()

        com.taxigroupe.tn.ui.UiInsets.pinTop(binding.toolbar)
        com.taxigroupe.tn.ui.UiInsets.pinBottom(binding.panelInner)

        binding.toolbar.setNavigationOnClickListener { goBackToLogin() }
        binding.switchOnline.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) goOnline() else goOffline()
        }
        ensurePermissions()
    }

    private fun goBackToLogin() {
        AlertDialog.Builder(this)
            .setMessage(R.string.back_confirm_exit)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (online) goOffline()
                session.clear()
                startActivity(
                    Intent(this, LoginActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                )
                finish()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun loadDemoRegionRoutes() {
        driverLat = 36.8065
        driverLng = 10.1815
        val region = store.resolveRegion(driverLat, driverLng)
            ?: store.getRegions().firstOrNull()
        if (region == null) {
            binding.cityText.text = getString(R.string.unknown_region)
            regionRoutes = emptyList()
            setupRouteSpinner()
            return
        }
        applyRegion(region)
    }

    private fun resolveRegionRoutes() {
        if (session.isDemo) {
            loadDemoRegionRoutes()
            return
        }
        if (!hasLocationPermission()) return
        val fused = LocationServices.getFusedLocationProviderClient(this)
        try {
            fused.lastLocation.addOnSuccessListener { location ->
                driverLat = location?.latitude ?: 36.8065
                driverLng = location?.longitude ?: 10.1815
                val region = store.resolveRegion(driverLat, driverLng)
                if (region == null) {
                    binding.cityText.text = getString(R.string.unknown_region)
                    regionRoutes = emptyList()
                    setupRouteSpinner()
                    return@addOnSuccessListener
                }
                applyRegion(region)
            }
        } catch (_: SecurityException) {
        }
    }

    private fun applyRegion(region: Region) {
        currentRegion = region
        cityId = region.cityId
        cityName = store.getCities().firstOrNull { it.id == region.cityId }?.name ?: region.cityId
        regionId = region.id
        regionName = region.name
        regionRoutes = store.getRoutesForRegion(region)
        binding.cityText.text = region.name
        leaflet.whenReady {
            leaflet.showRegion(region)
            leaflet.showUser(driverLat, driverLng)
            leaflet.focusUser(driverLat, driverLng, 14)
            setupRouteSpinner()
            drawSelectedRoute(fit = false)
        }
    }

    private fun setupRouteSpinner() {
        val labels = if (regionRoutes.isEmpty()) {
            listOf(getString(R.string.no_routes_nearby))
        } else {
            regionRoutes.map { it.name }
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
                    drawSelectedRoute(fit = true)
                }

                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            }
        )
    }

    private fun selectedRoute(): TaxiRoute? =
        regionRoutes.getOrNull(binding.routeSpinner.selectedItemPosition)

    private fun drawSelectedRoute(fit: Boolean = true) {
        val route = selectedRoute() ?: return
        leaflet.showRoutes(listOf(route), fit = fit)
        leaflet.showUser(driverLat, driverLng)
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
        val routeRegion = store.getRegion(route.regionId) ?: currentRegion
        val publishRegionId = routeRegion?.id ?: regionId
        val publishRegionName = routeRegion?.name ?: regionName
        ContextCompat.startForegroundService(
            this,
            Intent(this, DriverLocationService::class.java).apply {
                putExtra(DriverLocationService.EXTRA_ROUTE_ID, route.id)
                putExtra(DriverLocationService.EXTRA_ROUTE_NAME, route.name)
                putExtra(DriverLocationService.EXTRA_CITY_ID, cityId)
                putExtra(DriverLocationService.EXTRA_CITY_NAME, cityName)
                putExtra(DriverLocationService.EXTRA_REGION_ID, publishRegionId)
                putExtra(DriverLocationService.EXTRA_REGION_NAME, publishRegionName)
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
                    regionId = publishRegionId,
                    regionName = publishRegionName,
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
        if (missing.isEmpty()) resolveRegionRoutes()
        else permissionLauncher.launch(missing.toTypedArray())
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
}
