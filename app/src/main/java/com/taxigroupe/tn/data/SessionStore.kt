package com.taxigroupe.tn.data

import android.content.Context
import com.taxigroupe.tn.AppConfig

data class UserSession(
    val id: String,
    val name: String,
    val username: String,
    val phone: String,
    val role: String,
    val token: String,
    val demo: Boolean,
    val driverStatus: String = "none"
)

class SessionStore private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    val isLoggedIn: Boolean get() = !token.isNullOrBlank() && !userId.isNullOrBlank()

    val isDemo: Boolean
        get() = prefs.getBoolean(KEY_DEMO, false) ||
            AppConfig.isDemoAccount(phone.orEmpty(), name.orEmpty())

    val userId: String? get() = prefs.getString(KEY_ID, null)
    val name: String? get() = prefs.getString(KEY_NAME, null)
    val username: String? get() = prefs.getString(KEY_USERNAME, null)
    val phone: String? get() = prefs.getString(KEY_PHONE, null)
    val role: String? get() = prefs.getString(KEY_ROLE, null)
    val token: String? get() = prefs.getString(KEY_TOKEN, null)

    fun save(session: UserSession) {
        prefs.edit()
            .putString(KEY_ID, session.id)
            .putString(KEY_NAME, session.name)
            .putString(KEY_USERNAME, session.username)
            .putString(KEY_PHONE, session.phone)
            .putString(KEY_ROLE, session.role)
            .putString(KEY_TOKEN, session.token)
            .putBoolean(KEY_DEMO, session.demo)
            .putString(KEY_DRIVER_STATUS, session.driverStatus)
            .apply()
        AppConfig.sessionIsDemo = session.demo
    }

    fun clear() {
        prefs.edit().clear().apply()
        AppConfig.sessionIsDemo = false
    }

    /** Recharge le flag démo au démarrage de l’app. */
    fun syncRuntimeFlags() {
        AppConfig.sessionIsDemo = isDemo
    }

    fun sessionOrNull(): UserSession? {
        if (!isLoggedIn) return null
        return UserSession(
            id = userId!!,
            name = name.orEmpty(),
            username = username.orEmpty(),
            phone = phone.orEmpty(),
            role = role.orEmpty(),
            token = token!!,
            demo = isDemo,
            driverStatus = prefs.getString(KEY_DRIVER_STATUS, "none").orEmpty()
        )
    }

    companion object {
        private const val PREFS = "taxi_session_v1"
        private const val KEY_ID = "id"
        private const val KEY_NAME = "name"
        private const val KEY_USERNAME = "username"
        private const val KEY_PHONE = "phone"
        private const val KEY_ROLE = "role"
        private const val KEY_TOKEN = "token"
        private const val KEY_DEMO = "demo"
        private const val KEY_DRIVER_STATUS = "driver_status"

        @Volatile private var instance: SessionStore? = null

        fun get(context: Context): SessionStore =
            instance ?: synchronized(this) {
                instance ?: SessionStore(context).also { instance = it }
            }
    }
}
