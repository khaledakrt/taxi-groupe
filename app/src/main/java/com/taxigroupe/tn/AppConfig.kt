package com.taxigroupe.tn

/**
 * Compte test : khaled / 20000000 → GPS simulé + flotte démo.
 * Tout autre utilisateur → GPS réel + OTP.
 */
object AppConfig {
    const val API_BASE_URL = "http://5.189.190.131:8088/api"

    const val DEMO_PHONE = "20000000"
    const val DEMO_NAME = "khaled"
    const val DEMO_DRIVER_ID = "local-driver"

    /** Actif seulement après login du compte test (pas global APK). */
    @Volatile
    var sessionIsDemo: Boolean = false

    /** Compat : taxis simulés / Firebase off si session démo. */
    val DEMO_MODE: Boolean get() = sessionIsDemo

    fun normalizePhone(raw: String): String =
        raw.filter { it.isDigit() }.removePrefix("216")

    fun isDemoAccount(phone: String, name: String = ""): Boolean {
        val p = normalizePhone(phone)
        return p == DEMO_PHONE ||
            (name.trim().equals(DEMO_NAME, ignoreCase = true) && p == DEMO_PHONE)
    }
}
