package com.taxigroupe.tn.ui.auth

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.taxigroupe.tn.AppConfig
import com.taxigroupe.tn.R
import com.taxigroupe.tn.data.AuthApi
import com.taxigroupe.tn.data.CityRouteStore
import com.taxigroupe.tn.data.SessionStore
import com.taxigroupe.tn.data.model.UserRole
import com.taxigroupe.tn.databinding.ActivityLoginBinding
import com.taxigroupe.tn.ui.driver.DriverMapActivity
import com.taxigroupe.tn.ui.user.UserMapActivity
import kotlinx.coroutines.launch

class LoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoginBinding
    private lateinit var session: SessionStore
    private val api = AuthApi()
    private var pendingRole: UserRole = UserRole.USER

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)
        com.taxigroupe.tn.ui.UiInsets.pinVertical(binding.scroll)
        session = SessionStore.get(this)
        val store = CityRouteStore.get(this)
        lifecycleScope.launch {
            store.refreshFromApi()
        }

        if (session.isLoggedIn) {
            openHome(isApprovedDriver(session.role, session.sessionOrNull()?.driverStatus))
            return
        }

        binding.modeToggle.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val register = checkedId == R.id.btnModeRegister
            binding.formLogin.visibility = if (register) View.GONE else View.VISIBLE
            binding.formRegister.visibility = if (register) View.VISIBLE else View.GONE
            binding.formOtp.visibility = View.GONE
            binding.roleButtons.visibility = View.VISIBLE
        }

        binding.btnLogin.setOnClickListener { doLogin() }
        binding.btnDriver.setOnClickListener { startRegister(UserRole.DRIVER) }
        binding.btnUser.setOnClickListener { startRegister(UserRole.USER) }
        binding.btnVerifyOtp.setOnClickListener { finishRegister() }
    }

    private fun isApprovedDriver(role: String?, driverStatus: String?): Boolean {
        if (role != "driver") return false
        return driverStatus.isNullOrBlank() || driverStatus == "approved" || driverStatus == "none"
    }

    private fun doLogin() {
        val username = binding.inputLoginUsername.text?.toString()?.trim().orEmpty()
        val password = binding.inputLoginPassword.text?.toString().orEmpty()
        if (username.length < 3) {
            toast("Entre ton username")
            return
        }
        if (password.length < 4) {
            toast("Mot de passe trop court")
            return
        }

        setBusy(true)
        lifecycleScope.launch {
            try {
                val result = try {
                    api.login(username, password)
                } catch (_: Exception) {
                    if (username.equals(AppConfig.DEMO_NAME, true) &&
                        (password == AppConfig.DEMO_PHONE || password.equals(AppConfig.DEMO_NAME, true))
                    ) {
                        api.localDemoSession(
                            AppConfig.DEMO_NAME,
                            AppConfig.DEMO_NAME,
                            AppConfig.DEMO_PHONE,
                            "user"
                        )
                    } else {
                        throw IllegalStateException("Identifiants incorrects ou serveur indisponible")
                    }
                }
                session.save(result.session)
                if (result.session.driverStatus == "pending") {
                    toast(getString(R.string.driver_pending))
                }
                openHome(isApprovedDriver(result.session.role, result.session.driverStatus))
            } catch (e: Exception) {
                toast(e.message ?: "Connexion échouée")
            } finally {
                setBusy(false)
            }
        }
    }

    private fun startRegister(role: UserRole) {
        pendingRole = role
        val name = binding.inputName.text?.toString()?.trim().orEmpty()
        val username = binding.inputUsername.text?.toString()?.trim().orEmpty()
        val phone = AppConfig.normalizePhone(binding.inputPhone.text?.toString().orEmpty())
        val password = binding.inputPassword.text?.toString().orEmpty()
        val confirm = binding.inputPasswordConfirm.text?.toString().orEmpty()

        if (name.length < 2) {
            toast("Entre ton nom")
            return
        }
        if (username.length < 3) {
            toast("Username (min 3 caractères)")
            return
        }
        if (phone.length < 8) {
            toast("Numéro de téléphone invalide")
            return
        }
        if (password.length < 4) {
            toast("Mot de passe (min 4 caractères)")
            return
        }
        if (password != confirm) {
            toast("Les mots de passe ne correspondent pas")
            return
        }

        setBusy(true)
        lifecycleScope.launch {
            try {
                if (AppConfig.isDemoAccount(phone, name) || username.equals(AppConfig.DEMO_NAME, true)) {
                    val result = try {
                        api.register(name, username, phone, password, role.name.lowercase(), "")
                    } catch (_: Exception) {
                        api.localDemoSession(name, username, phone, role.name.lowercase())
                    }
                    session.save(result.session)
                    openHome(isApprovedDriver(result.session.role, result.session.driverStatus))
                    return@launch
                }
                val otp = api.requestOtp(name, username, phone, role.name.lowercase())
                if (otp.skipOtp) {
                    val result = api.register(name, username, phone, password, role.name.lowercase(), "")
                    session.save(result.session)
                    openHome(isApprovedDriver(result.session.role, result.session.driverStatus))
                    return@launch
                }
                binding.roleButtons.visibility = View.GONE
                binding.formOtp.visibility = View.VISIBLE
                binding.otpStatus.text = otp.message
                if (otp.code.isNotBlank()) {
                    binding.inputOtp.setText(otp.code)
                }
                toast(otp.message)
            } catch (e: Exception) {
                toast(e.message ?: "Impossible d’envoyer le code")
            } finally {
                setBusy(false)
            }
        }
    }

    private fun finishRegister() {
        val name = binding.inputName.text?.toString()?.trim().orEmpty()
        val username = binding.inputUsername.text?.toString()?.trim().orEmpty()
        val phone = AppConfig.normalizePhone(binding.inputPhone.text?.toString().orEmpty())
        val password = binding.inputPassword.text?.toString().orEmpty()
        val otp = binding.inputOtp.text?.toString()?.trim().orEmpty()
        if (otp.length < 4) {
            toast("Entre le code reçu")
            return
        }
        setBusy(true)
        lifecycleScope.launch {
            try {
                val result = api.register(
                    name,
                    username,
                    phone,
                    password,
                    pendingRole.name.lowercase(),
                    otp
                )
                session.save(result.session)
                if (result.session.driverStatus == "pending") {
                    toast(getString(R.string.driver_pending))
                }
                openHome(isApprovedDriver(result.session.role, result.session.driverStatus))
            } catch (e: Exception) {
                toast(e.message ?: "Code invalide")
            } finally {
                setBusy(false)
            }
        }
    }

    private fun openHome(driver: Boolean) {
        startActivity(
            Intent(
                this,
                if (driver) DriverMapActivity::class.java else UserMapActivity::class.java
            )
        )
        finish()
    }

    private fun setBusy(busy: Boolean) {
        binding.btnLogin.isEnabled = !busy
        binding.btnDriver.isEnabled = !busy
        binding.btnUser.isEnabled = !busy
        binding.btnVerifyOtp.isEnabled = !busy
    }

    private fun toast(msg: String) =
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
