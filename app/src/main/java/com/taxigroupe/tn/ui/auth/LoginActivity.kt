package com.taxigroupe.tn.ui.auth

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.taxigroupe.tn.AppConfig
import com.taxigroupe.tn.data.CityRouteStore
import com.taxigroupe.tn.data.DriverRepository
import com.taxigroupe.tn.data.model.UserRole
import com.taxigroupe.tn.databinding.ActivityLoginBinding
import com.taxigroupe.tn.ui.driver.DriverMapActivity
import com.taxigroupe.tn.ui.user.UserMapActivity
import kotlinx.coroutines.launch

class LoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoginBinding
    private val repository = DriverRepository()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)

        CityRouteStore.get(this)

        if (AppConfig.DEMO_MODE) {
            binding.demoBanner.visibility = View.VISIBLE
        }

        binding.btnDriver.setOnClickListener { enterAs(UserRole.DRIVER) }
        binding.btnUser.setOnClickListener { enterAs(UserRole.USER) }
    }

    private fun enterAs(role: UserRole) {
        val name = binding.inputName.text?.toString()?.trim().orEmpty()
        val phone = binding.inputPhone.text?.toString()?.trim().orEmpty()
        if (name.isBlank()) {
            Toast.makeText(this, "Entre ton nom", Toast.LENGTH_SHORT).show()
            return
        }

        binding.btnDriver.isEnabled = false
        binding.btnUser.isEnabled = false

        lifecycleScope.launch {
            try {
                repository.ensureSignedInAnonymously()
                if (role == UserRole.DRIVER) {
                    repository.upsertProfile(name, phone)
                    startActivity(Intent(this@LoginActivity, DriverMapActivity::class.java))
                } else {
                    startActivity(Intent(this@LoginActivity, UserMapActivity::class.java))
                }
                finish()
            } catch (e: Exception) {
                Toast.makeText(
                    this@LoginActivity,
                    "Connexion Firebase échouée: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
                binding.btnDriver.isEnabled = true
                binding.btnUser.isEnabled = true
            }
        }
    }
}
