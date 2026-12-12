package com.taxigroupe.tn.data

import com.google.firebase.Timestamp
import com.taxigroupe.tn.data.model.Driver
import com.taxigroupe.tn.data.model.LatLngPoint
import com.taxigroupe.tn.data.model.TaxiRoute
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Fait avancer les taxis démo le long des lignes fixes (temps réel simulé).
 */
object DemoFleetSimulator {

    private var job: Job? = null
    private val progress = mutableMapOf<String, Double>() // 0..1 le long du path
    private val direction = mutableMapOf<String, Int>() // +1 / -1

    fun start(
        scope: CoroutineScope,
        routes: List<TaxiRoute>,
        store: CityRouteStore? = null
    ) {
        if (job?.isActive == true) return
        DemoDriverStore.seedIfEmpty()
        val byId = routes.associateBy { it.id }
        job = scope.launch {
            while (isActive) {
                val snapshot = DemoDriverStore.snapshot()
                snapshot.forEach { (id, driver) ->
                    if (!driver.online) return@forEach
                    val route = byId[driver.routeId] ?: return@forEach
                    if (route.path.size < 2) return@forEach

                    var t = progress.getOrPut(id) { Math.random() }
                    var dir = direction.getOrPut(id) { if (Math.random() < 0.5) 1 else -1 }
                    // Avance le long du tracé rue (pas plus dense = plus fluide)
                    t += dir * 0.012
                    if (t >= 1.0) {
                        t = 1.0
                        dir = -1
                    } else if (t <= 0.0) {
                        t = 0.0
                        dir = 1
                    }
                    progress[id] = t
                    direction[id] = dir

                    val point = pointAlong(route.path, t)
                    val region = store?.resolveRegion(point.lat, point.lng)
                    DemoDriverStore.upsert(
                        driver.copy(
                            lat = point.lat,
                            lng = point.lng,
                            regionId = region?.id ?: driver.regionId,
                            regionName = region?.name ?: driver.regionName,
                            updatedAt = Timestamp.now()
                        )
                    )
                }
                delay(1_200)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private fun pointAlong(path: List<LatLngPoint>, t: Double): LatLngPoint {
        if (path.size == 1) return path.first()
        val clamped = t.coerceIn(0.0, 1.0)
        val segFloat = clamped * (path.size - 1)
        val i = segFloat.toInt().coerceIn(0, path.size - 2)
        val local = segFloat - i
        val a = path[i]
        val b = path[i + 1]
        return LatLngPoint(
            a.lat + (b.lat - a.lat) * local,
            a.lng + (b.lng - a.lng) * local
        )
    }
}
