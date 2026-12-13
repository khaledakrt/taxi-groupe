package com.taxigroupe.tn.data

import com.taxigroupe.tn.AppConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class OtpRequestResult(
    val ok: Boolean,
    val demo: Boolean,
    val skipOtp: Boolean,
    val message: String,
    val code: String = ""
)

data class AuthResult(
    val token: String,
    val session: UserSession
)

data class LocationPoint(
    val lat: Double,
    val lng: Double,
    val at: String
)

class AuthApi {

    suspend fun requestOtp(
        name: String,
        username: String,
        phone: String,
        role: String
    ): OtpRequestResult = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("name", name)
            .put("username", username)
            .put("phone", phone)
            .put("role", role)
        val json = post("/auth/request-otp", body)
        if (!json.optBoolean("ok", false)) {
            throw IllegalStateException(json.optString("error", "OTP impossible"))
        }
        OtpRequestResult(
            ok = true,
            demo = json.optBoolean("demo", false),
            skipOtp = json.optBoolean("skipOtp", false),
            message = json.optString("message", "Code envoyé"),
            code = json.optString("code", "")
        )
    }

    suspend fun register(
        name: String,
        username: String,
        phone: String,
        password: String,
        role: String,
        otp: String = ""
    ): AuthResult = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("name", name)
            .put("username", username)
            .put("phone", phone)
            .put("password", password)
            .put("role", role)
            .put("otp", otp)
        parseAuth(post("/auth/register", body))
    }

    suspend fun login(username: String, password: String): AuthResult = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("username", username)
            .put("password", password)
        parseAuth(post("/auth/login", body))
    }

    private fun parseAuth(json: JSONObject): AuthResult {
        if (!json.optBoolean("ok", false)) {
            throw IllegalStateException(json.optString("error", "Authentification échouée"))
        }
        val user = json.getJSONObject("user")
        return AuthResult(
            token = json.getString("token"),
            session = UserSession(
                id = user.getString("id"),
                name = user.optString("name"),
                username = user.optString("username"),
                phone = user.optString("phone"),
                role = user.optString("role"),
                token = json.getString("token"),
                demo = user.optBoolean("demo", false),
                driverStatus = user.optString("driverStatus", "none")
            )
        )
    }

    /** Connexion locale hors-ligne pour le compte démo si l’API est down. */
    fun localDemoSession(name: String, username: String, phone: String, role: String): AuthResult {
        val session = UserSession(
            id = "demo-khaled",
            name = name.ifBlank { AppConfig.DEMO_NAME },
            username = username.ifBlank { AppConfig.DEMO_NAME },
            phone = AppConfig.normalizePhone(phone),
            role = role,
            token = "local-demo",
            demo = true,
            driverStatus = if (role == "driver") "approved" else "none"
        )
        return AuthResult(token = session.token, session = session)
    }

    suspend fun postLocation(token: String, lat: Double, lng: Double) = withContext(Dispatchers.IO) {
        if (token == "local-demo") return@withContext
        val body = JSONObject().put("lat", lat).put("lng", lng)
        post("/me/location", body, token)
    }

    suspend fun locationHistory(token: String): List<LocationPoint> = withContext(Dispatchers.IO) {
        if (token == "local-demo") return@withContext emptyList()
        val json = get("/me/locations", token)
        val arr = json.optJSONArray("locations") ?: return@withContext emptyList()
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    LocationPoint(
                        lat = o.getDouble("lat"),
                        lng = o.getDouble("lng"),
                        at = o.optString("at")
                    )
                )
            }
        }
    }

    private fun post(path: String, body: JSONObject, token: String? = null): JSONObject {
        val conn = (URL(AppConfig.API_BASE_URL + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            if (!token.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $token")
            doOutput = true
            connectTimeout = 12_000
            readTimeout = 12_000
        }
        OutputStreamWriter(conn.outputStream).use { it.write(body.toString()) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = BufferedReader(InputStreamReader(stream)).use { it.readText() }
        val json = JSONObject(if (text.isBlank()) "{}" else text)
        if (code !in 200..299) {
            throw IllegalStateException(json.optString("error", "HTTP $code"))
        }
        return json
    }

    private fun get(path: String, token: String): JSONObject {
        val conn = (URL(AppConfig.API_BASE_URL + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("Authorization", "Bearer $token")
            connectTimeout = 12_000
            readTimeout = 12_000
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = BufferedReader(InputStreamReader(stream)).use { it.readText() }
        val json = JSONObject(if (text.isBlank()) "{}" else text)
        if (code !in 200..299) {
            throw IllegalStateException(json.optString("error", "HTTP $code"))
        }
        return json
    }
}
