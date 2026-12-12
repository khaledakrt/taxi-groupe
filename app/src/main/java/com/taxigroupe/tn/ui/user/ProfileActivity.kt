package com.taxigroupe.tn.ui.user

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.taxigroupe.tn.R
import com.taxigroupe.tn.data.AuthApi
import com.taxigroupe.tn.data.SessionStore
import com.taxigroupe.tn.databinding.ActivityProfileBinding
import com.taxigroupe.tn.ui.auth.LoginActivity
import kotlinx.coroutines.launch

class ProfileActivity : AppCompatActivity() {

    private lateinit var binding: ActivityProfileBinding
    private lateinit var session: SessionStore
    private val api = AuthApi()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityProfileBinding.inflate(layoutInflater)
        setContentView(binding.root)
        com.taxigroupe.tn.ui.UiInsets.pinTop(binding.toolbar)
        com.taxigroupe.tn.ui.UiInsets.pinBottom(binding.bottomBar)
        session = SessionStore.get(this)

        binding.toolbar.setNavigationOnClickListener { finish() }

        val s = session.sessionOrNull()
        if (s == null) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }

        binding.profileInfo.text = buildString {
            append("Nom : ${s.name}\n")
            append("Username : @${s.username}\n")
            append("Tél : ${s.phone}\n")
            append("Rôle : ${s.role}\n")
            if (s.demo) append("Mode : test (GPS simulé Tunis)")
            else append("Mode : réel (GPS téléphone)")
        }

        binding.btnLogout.setOnClickListener {
            session.clear()
            startActivity(
                Intent(this, LoginActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            )
            finish()
        }

        lifecycleScope.launch {
            try {
                val points = api.locationHistory(s.token)
                binding.historyText.text = if (points.isEmpty()) {
                    getString(R.string.no_location_history)
                } else {
                    points.take(50).joinToString("\n\n") { p ->
                        "${p.at}\n${"%.5f".format(p.lat)}, ${"%.5f".format(p.lng)}"
                    }
                }
            } catch (e: Exception) {
                binding.historyText.text = e.message ?: getString(R.string.no_location_history)
            }
        }
    }
}
