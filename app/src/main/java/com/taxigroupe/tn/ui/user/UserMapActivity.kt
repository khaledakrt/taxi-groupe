package com.taxigroupe.tn.ui.user

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.taxigroupe.tn.AppConfig
import com.taxigroupe.tn.R
import com.taxigroupe.tn.data.CityRouteStore
import com.taxigroupe.tn.data.DemoFleetSimulator
import com.taxigroupe.tn.data.DriverRepository
import com.taxigroupe.tn.data.RouteCatalog
import com.taxigroupe.tn.data.model.Region
import com.taxigroupe.tn.data.model.TaxiRoute
import com.taxigroupe.tn.databinding.ActivityUserMapBinding
import com.taxigroupe.tn.map.LeafletMapController
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout

class UserMapActivity : AppCompatActivity() {

    private lateinit var binding: ActivityUserMapBinding
    private lateinit var store: CityRouteStore
    private lateinit var leaflet: LeafletMapController
    private val repository = DriverRepository()
    private var listenJob: Job? = null
    private var currentRegion: Region? = null
    private var nearbyRoutes: List<TaxiRoute> = emptyList()
    private var selectedRouteId: String? = null
    private var userLat = 36.8065
    private var userLng = 10.1815

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted || AppConfig.DEMO_MODE) resolveRegionAndListen()
        else Toast.makeText(this, R.string.permission_denied, Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityUserMapBinding.inflate(layoutInflater)
        setContentView(binding.root)
        store = CityRouteStore.get(this)
        leaflet = LeafletMapController(binding.map)
        leaflet.setup()

        binding.btnRefresh.setOnClickListener { resolveRegionAndListen() }
        binding.routeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                selectedRouteId = if (position == 0) null else nearbyRoutes.getOrNull(position - 1)?.id
                binding.routeHint.text = selectedRouteId?.let { store.getRoute(it)?.description }.orEmpty()
                // Une ligne choisie → seulement celle-là, cadrée sur le map
                pushRoutesToMap(fitSelected = selectedRouteId != null)
                if (selectedRouteId == null) {
                    leaflet.focusUser(userLat, userLng, 14)
                }
                currentRegion?.let { startListening(it, selectedRouteId) }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        ensurePermissions()
    }

    override fun onResume() {
        super.onResume()
        currentRegion?.let { region ->
            if (AppConfig.DEMO_MODE) {
                DemoFleetSimulator.start(
                    lifecycleScope,
                    store.getRoutesForRegion(region),
                    store
                )
            }
        }
    }

    override fun onPause() {
        if (AppConfig.DEMO_MODE) DemoFleetSimulator.stop()
        super.onPause()
    }

    override fun onDestroy() {
        listenJob?.cancel()
        DemoFleetSimulator.stop()
        super.onDestroy()
    }

    private fun ensurePermissions() {
        val needed = listOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) resolveRegionAndListen()
        else permissionLauncher.launch(missing.toTypedArray())
    }

    private fun resolveRegionAndListen() {
        if (AppConfig.DEMO_MODE) {
            userLat = 36.8065
            userLng = 10.1815
            val demoRegion = store.resolveRegion(userLat, userLng)
            if (demoRegion == null) {
                binding.cityText.text = getString(R.string.unknown_region)
                binding.routeHint.text = "Aucune région ouverte (admin web)"
                return
            }
            applyRegion(demoRegion)
            return
        }

        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (fine != PackageManager.PERMISSION_GRANTED && coarse != PackageManager.PERMISSION_GRANTED) return

        lifecycleScope.launch {
            try {
                val fused = LocationServices.getFusedLocationProviderClient(this@UserMapActivity)
                val location = try {
                    withTimeout(4_000) {
                        fused.getCurrentLocation(
                            Priority.PRIORITY_BALANCED_POWER_ACCURACY,
                            CancellationTokenSource().token
                        ).await() ?: fused.lastLocation.await()
                    }
                } catch (_: Exception) {
                    null
                }
                if (location == null) {
                    Toast.makeText(this@UserMapActivity, R.string.location_unavailable, Toast.LENGTH_LONG).show()
                    return@launch
                }
                userLat = location.latitude
                userLng = location.longitude
                val region = store.resolveRegion(userLat, userLng)
                if (region == null) {
                    binding.cityText.text = getString(R.string.unknown_region)
                    binding.countText.text = getString(R.string.taxis_count, 0)
                    binding.routeHint.text = getString(R.string.region_not_supported)
                    nearbyRoutes = emptyList()
                    setupRouteSpinner()
                    return@launch
                }
                applyRegion(region)
            } catch (e: Exception) {
                Toast.makeText(this@UserMapActivity, e.message ?: "Erreur", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun applyRegion(region: Region) {
        currentRegion = region
        binding.cityText.text = region.name
        nearbyRoutes = store.nearbyRoutes(
            cityId = region.cityId,
            userLat = userLat,
            userLng = userLng,
            regionId = region.id
        ).map { it.first }
        if (nearbyRoutes.isEmpty()) nearbyRoutes = store.getRoutesForRegion(region)
        setupRouteSpinner()
        leaflet.whenReady {
            leaflet.showRegion(region)
            leaflet.showUser(userLat, userLng)
            // Ouverture : zoom sur ma position (pas toute la wilaya)
            leaflet.focusUser(userLat, userLng, 14)
            pushRoutesToMap(fitSelected = false)
        }
        startListening(region, selectedRouteId)
        if (AppConfig.DEMO_MODE) {
            DemoFleetSimulator.start(
                lifecycleScope,
                store.getRoutesForRegion(region),
                store
            )
        }
    }

    private fun pushRoutesToMap(fitSelected: Boolean = false) {
        val routes = if (selectedRouteId == null) nearbyRoutes
        else nearbyRoutes.filter { it.id == selectedRouteId }
        leaflet.showRoutes(routes, fit = fitSelected && selectedRouteId != null)
    }

    private fun setupRouteSpinner() {
        val labels = mutableListOf(getString(R.string.all_routes))
        labels += nearbyRoutes.map { route ->
            val dist = RouteCatalog.minDistanceToPath(userLat, userLng, route.path)
            "${route.name} (~${dist.toInt()} m)"
        }
        binding.routeSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            labels
        )
        binding.routeHint.text = if (nearbyRoutes.isEmpty()) {
            getString(R.string.no_routes_nearby)
        } else {
            nearbyRoutes.first().description
        }
    }

    private fun startListening(region: Region, routeId: String?) {
        listenJob?.cancel()
        listenJob = lifecycleScope.launch {
            repository.observeOnlineDrivers(
                cityId = region.cityId,
                regionId = region.id,
                routeId = routeId
            ).collect { drivers ->
                binding.countText.text = getString(R.string.taxis_count, drivers.size)
                leaflet.showTaxis(drivers)
            }
        }
    }
}
