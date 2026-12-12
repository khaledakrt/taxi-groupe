package com.taxigroupe.tn.location

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.taxigroupe.tn.R
import com.taxigroupe.tn.TaxiGroupeApp
import com.taxigroupe.tn.data.CityRouteStore
import com.taxigroupe.tn.data.DriverRepository
import com.taxigroupe.tn.ui.driver.DriverMapActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Partage la position GPS du chauffeur sur sa ligne fixe (filtrée par région).
 */
class DriverLocationService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val repository = DriverRepository()
    private val fused by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private val store by lazy { CityRouteStore.get(this) }

    private var lastLat = Double.NaN
    private var lastLng = Double.NaN
    private var routeId: String = ""
    private var routeName: String = ""
    private var forcedCityId: String = ""
    private var forcedCityName: String = ""
    private var forcedRegionId: String = ""
    private var forcedRegionName: String = ""

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val location = result.lastLocation ?: return
            val lat = location.latitude
            val lng = location.longitude

            if (!lastLat.isNaN()) {
                val moved = distanceMeters(lastLat, lastLng, lat, lng)
                if (moved < MIN_DISTANCE_METERS) return
            }
            lastLat = lat
            lastLng = lng

            val city = store.resolveCity(lat, lng)
            val region = store.resolveRegion(lat, lng)
            val cityId = forcedCityId.ifBlank { city?.id ?: "unknown" }
            val cityName = forcedCityName.ifBlank { city?.name ?: "Hors zone" }
            val regionId = forcedRegionId.ifBlank { region?.id.orEmpty() }
            val regionName = forcedRegionName.ifBlank { region?.name.orEmpty() }
            scope.launch {
                repository.publishLocation(
                    lat = lat,
                    lng = lng,
                    cityId = cityId,
                    cityName = cityName,
                    online = true,
                    regionId = regionId,
                    regionName = regionName,
                    routeId = routeId,
                    routeName = routeName
                )
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSharing()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                routeId = intent?.getStringExtra(EXTRA_ROUTE_ID).orEmpty()
                routeName = intent?.getStringExtra(EXTRA_ROUTE_NAME).orEmpty()
                forcedCityId = intent?.getStringExtra(EXTRA_CITY_ID).orEmpty()
                forcedCityName = intent?.getStringExtra(EXTRA_CITY_NAME).orEmpty()
                forcedRegionId = intent?.getStringExtra(EXTRA_REGION_ID).orEmpty()
                forcedRegionName = intent?.getStringExtra(EXTRA_REGION_NAME).orEmpty()
                startSharing()
            }
        }
        return START_STICKY
    }

    private fun startSharing() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, INTERVAL_MS)
            .setMinUpdateIntervalMillis(INTERVAL_MS)
            .setMinUpdateDistanceMeters(MIN_DISTANCE_METERS)
            .build()

        try {
            fused.requestLocationUpdates(request, callback, Looper.getMainLooper())
        } catch (_: SecurityException) {
            stopSelf()
        }
    }

    private fun stopSharing() {
        fused.removeLocationUpdates(callback)
        scope.launch { repository.setOffline() }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, DriverMapActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, DriverLocationService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = when {
            routeName.isNotBlank() && forcedRegionName.isNotBlank() ->
                "$forcedRegionName · $routeName"
            routeName.isNotBlank() -> "Ligne : $routeName"
            else -> getString(R.string.location_notification_text)
        }
        return NotificationCompat.Builder(this, TaxiGroupeApp.CHANNEL_LOCATION)
            .setContentTitle(getString(R.string.location_notification_title))
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_taxi)
            .setContentIntent(open)
            .addAction(0, getString(R.string.go_offline), stop)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        fused.removeLocationUpdates(callback)
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_STOP = "com.taxigroupe.tn.STOP_LOCATION"
        const val EXTRA_ROUTE_ID = "route_id"
        const val EXTRA_ROUTE_NAME = "route_name"
        const val EXTRA_CITY_ID = "city_id"
        const val EXTRA_CITY_NAME = "city_name"
        const val EXTRA_REGION_ID = "region_id"
        const val EXTRA_REGION_NAME = "region_name"
        private const val NOTIFICATION_ID = 1001
        private const val INTERVAL_MS = 8_000L
        private const val MIN_DISTANCE_METERS = 25f

        private fun distanceMeters(
            lat1: Double,
            lng1: Double,
            lat2: Double,
            lng2: Double
        ): Float {
            val result = FloatArray(1)
            android.location.Location.distanceBetween(lat1, lng1, lat2, lng2, result)
            return result[0]
        }
    }
}
