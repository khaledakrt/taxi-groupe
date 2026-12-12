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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)
        com.taxigroupe.tn.ui.UiInsets.pinVertical(binding.scroll)
        session = SessionStore.get(this)
        CityRouteStore.get(this)

        if (session.isLoggedIn) {
            openHome(session.role == "driver")
            return
        }

        binding.modeToggle.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val register = checkedId == R.id.btnModeRegister
            binding.formLogin.visibility = if (register) View.GONE else View.VISIBLE
            binding.formRegister.visibility = if (register) View.VISIBLE else View.GONE
        }

        binding.btnLogin.setOnClickListener { doLogin() }
        binding.btnDriver.setOnClickListener { doRegister(UserRole.DRIVER) }
        binding.btnUser.setOnClickListener { doRegister(UserRole.USER) }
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
                    // Compte test hors-ligne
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
                if (result.session.demo) binding.demoBanner.visibility = View.VISIBLE
                openHome(result.session.role == "driver")
            } catch (e: Exception) {
                toast(e.message ?: "Connexion échouée")
            } finally {
                setBusy(false)
            }
        }
    }

    private fun doRegister(role: UserRole) {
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
                val result = if (AppConfig.isDemoAccount(phone, name) ||
                    username.equals(AppConfig.DEMO_NAME, true)
                ) {
                    try {
                        api.register(name, username, phone, password, role.name.lowercase())
                    } catch (_: Exception) {
                        api.localDemoSession(name, username, phone, role.name.lowercase())
                    }.let { it.copy(session = it.session.copy(demo = true)) }
                } else {
                    api.register(name, username, phone, password, role.name.lowercase())
                }
                session.save(result.session)
                if (result.session.demo) binding.demoBanner.visibility = View.VISIBLE
                openHome(role == UserRole.DRIVER)
            } catch (e: Exception) {
                toast(e.message ?: "Inscription échouée")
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
    }

    private fun toast(msg: String) =
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
