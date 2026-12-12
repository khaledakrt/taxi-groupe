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
import android.content.Intent
import androidx.appcompat.app.AlertDialog
import com.taxigroupe.tn.R
import com.taxigroupe.tn.data.AuthApi
import com.taxigroupe.tn.data.CityRouteStore
import com.taxigroupe.tn.data.DemoFleetSimulator
import com.taxigroupe.tn.data.DriverRepository
import com.taxigroupe.tn.data.RouteCatalog
import com.taxigroupe.tn.data.SessionStore
import com.taxigroupe.tn.data.model.Region
import com.taxigroupe.tn.data.model.TaxiRoute
import com.taxigroupe.tn.databinding.ActivityUserMapBinding
import com.taxigroupe.tn.map.LeafletMapController
import com.taxigroupe.tn.ui.auth.LoginActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout

class UserMapActivity : AppCompatActivity() {

    private lateinit var binding: ActivityUserMapBinding
    private lateinit var store: CityRouteStore
    private lateinit var session: SessionStore
    private lateinit var leaflet: LeafletMapController
    private val repository = DriverRepository()
    private val authApi = AuthApi()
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
        if (granted || session.isDemo) resolveRegionAndListen()
        else Toast.makeText(this, R.string.permission_denied, Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityUserMapBinding.inflate(layoutInflater)
        setContentView(binding.root)
        store = CityRouteStore.get(this)
        lifecycleScope.launch {
            store.refreshFromApi()
            if (::binding.isInitialized) resolveRegionAndListen()
        }
        session = SessionStore.get(this)
        session.syncRuntimeFlags()
        leaflet = LeafletMapController(binding.map)
        leaflet.setup()

        com.taxigroupe.tn.ui.UiInsets.pinTop(binding.toolbar)
        com.taxigroupe.tn.ui.UiInsets.pinBottom(binding.panelInner)

        binding.toolbar.setNavigationOnClickListener { goBackToLogin() }
        binding.toolbar.inflateMenu(R.menu.menu_user_map)
        binding.toolbar.setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.action_profile) {
                startActivity(Intent(this, ProfileActivity::class.java))
                true
            } else false
        }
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
            if (session.isDemo) {
                DemoFleetSimulator.start(
                    lifecycleScope,
                    store.getRoutesForRegion(region),
                    store
                )
            }
        }
    }

    override fun onPause() {
        if (session.isDemo) DemoFleetSimulator.stop()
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
        // Compte test khaled uniquement → position fictive Tunis
        if (session.isDemo) {
            userLat = 36.8065
            userLng = 10.1815
            val demoRegion = store.resolveRegion(userLat, userLng)
            if (demoRegion == null) {
                binding.cityText.text = getString(R.string.unknown_region)
                binding.routeHint.text = getString(R.string.region_not_supported)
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
                postLocationHistory(userLat, userLng)
                val region = store.resolveRegion(userLat, userLng)
                if (region == null) {
                    binding.cityText.text = getString(R.string.unknown_region)
                    binding.countText.text = getString(R.string.taxis_count, 0)
                    binding.routeHint.text = getString(R.string.region_not_supported)
                    nearbyRoutes = emptyList()
                    setupRouteSpinner()
                    leaflet.whenReady {
                        leaflet.showUser(userLat, userLng)
                        leaflet.focusUser(userLat, userLng, 14)
                    }
                    return@launch
                }
                applyRegion(region)
            } catch (e: Exception) {
                Toast.makeText(this@UserMapActivity, e.message ?: "Erreur", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun postLocationHistory(lat: Double, lng: Double) {
        val token = session.token ?: return
        lifecycleScope.launch {
            runCatching { authApi.postLocation(token, lat, lng) }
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
        if (session.isDemo) {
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

    private fun goBackToLogin() {
        AlertDialog.Builder(this)
            .setMessage(R.string.back_confirm_exit)
            .setPositiveButton(android.R.string.ok) { _, _ ->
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
}
