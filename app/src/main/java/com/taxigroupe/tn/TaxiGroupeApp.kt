package com.taxigroupe.tn

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.taxigroupe.tn.data.SessionStore

class TaxiGroupeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        SessionStore.get(this).syncRuntimeFlags()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_LOCATION,
                getString(R.string.location_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_LOCATION = "driver_location"
    }
}
