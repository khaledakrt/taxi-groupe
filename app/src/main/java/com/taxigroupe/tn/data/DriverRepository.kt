package com.taxigroupe.tn.data

import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import com.taxigroupe.tn.AppConfig
import com.taxigroupe.tn.data.model.Driver
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.tasks.await

class DriverRepository {

    private val auth: FirebaseAuth? by lazy {
        if (AppConfig.DEMO_MODE) null
        else runCatching { FirebaseAuth.getInstance() }.getOrNull()
    }

    private val db: FirebaseFirestore? by lazy {
        if (AppConfig.DEMO_MODE) null
        else runCatching { FirebaseFirestore.getInstance() }.getOrNull()
    }

    fun currentUid(): String? =
        if (AppConfig.DEMO_MODE) AppConfig.DEMO_DRIVER_ID else auth?.currentUser?.uid

    suspend fun ensureSignedInAnonymously() {
        if (AppConfig.DEMO_MODE) {
            DemoDriverStore.seedIfEmpty()
            return
        }
        val firebaseAuth = auth ?: return
        if (firebaseAuth.currentUser == null) {
            runCatching { firebaseAuth.signInAnonymously().await() }
        }
    }

    suspend fun upsertProfile(name: String, phone: String) {
        if (AppConfig.DEMO_MODE) return
        val uid = currentUid() ?: return
        val collection = db?.collection(COLLECTION) ?: return
        collection.document(uid).set(
            mapOf(
                "name" to name,
                "phone" to phone
            ),
            SetOptions.merge()
        ).await()
    }

    suspend fun publishLocation(
        lat: Double,
        lng: Double,
        cityId: String,
        cityName: String,
        online: Boolean,
        regionId: String = "",
        regionName: String = "",
        routeId: String = "",
        routeName: String = "",
        seatsAvailable: Int = 4,
        name: String = "Mon taxi groupe",
        phone: String = ""
    ) {
        val uid = currentUid() ?: return
        if (AppConfig.DEMO_MODE) {
            DemoDriverStore.upsert(
                Driver(
                    id = uid,
                    name = name,
                    phone = phone,
                    lat = lat,
                    lng = lng,
                    cityId = cityId,
                    cityName = cityName,
                    regionId = regionId,
                    regionName = regionName,
                    routeId = routeId,
                    routeName = routeName,
                    online = online,
                    seatsAvailable = seatsAvailable,
                    updatedAt = Timestamp.now()
                )
            )
            return
        }
        val collection = db?.collection(COLLECTION) ?: return
        collection.document(uid).set(
            mapOf(
                "lat" to lat,
                "lng" to lng,
                "cityId" to cityId,
                "cityName" to cityName,
                "regionId" to regionId,
                "regionName" to regionName,
                "routeId" to routeId,
                "routeName" to routeName,
                "online" to online,
                "seatsAvailable" to seatsAvailable,
                "updatedAt" to Timestamp.now()
            ),
            SetOptions.merge()
        ).await()
    }

    suspend fun setOffline() {
        val uid = currentUid() ?: return
        if (AppConfig.DEMO_MODE) {
            DemoDriverStore.setOffline(uid)
            return
        }
        val collection = db?.collection(COLLECTION) ?: return
        collection.document(uid).set(
            mapOf(
                "online" to false,
                "updatedAt" to Timestamp.now()
            ),
            SetOptions.merge()
        ).await()
    }

    fun observeOnlineDrivers(
        cityId: String,
        regionId: String? = null,
        routeId: String? = null
    ): Flow<List<Driver>> {
        if (AppConfig.DEMO_MODE) {
            DemoDriverStore.seedIfEmpty()
            return DemoDriverStore.observe(cityId, regionId, routeId)
        }
        val collection = db?.collection(COLLECTION) ?: return flowOf(emptyList())
        return callbackFlow {
            val registration: ListenerRegistration = collection
                .whereEqualTo("cityId", cityId)
                .whereEqualTo("online", true)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        trySend(emptyList())
                        return@addSnapshotListener
                    }
                    val now = System.currentTimeMillis()
                    val list = snapshot?.documents
                        ?.map { Driver.from(it.id, it.data ?: emptyMap()) }
                        ?.filter { driver ->
                            val updated = driver.updatedAt?.toDate()?.time ?: 0L
                            val fresh = now - updated <= STALE_MS
                            val regionOk = regionId.isNullOrBlank() || driver.regionId == regionId
                            val routeOk = routeId.isNullOrBlank() || driver.routeId == routeId
                            fresh && regionOk && routeOk
                        }
                        ?: emptyList()
                    trySend(list)
                }
            awaitClose { registration.remove() }
        }
    }

    companion object {
        const val COLLECTION = "drivers"
        const val STALE_MS = 90_000L
    }
}
