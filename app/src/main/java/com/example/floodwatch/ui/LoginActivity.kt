package com.example.floodwatch.ui

import com.example.floodwatch.data.SupabaseClient
import com.example.floodwatch.data.AccountAccess
import com.example.floodwatch.util.PasswordRules
import com.example.floodwatch.util.UiError
import com.example.floodwatch.util.toUiError
import com.example.floodwatch.R

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.lifecycleScope
import com.example.floodwatch.databinding.ActivityLoginBinding
import com.google.android.gms.maps.MapsInitializer
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.handleDeeplinks
import io.github.jan.supabase.auth.providers.builtin.Email
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException

class LoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoginBinding
    private var restoreJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_FloodWatch)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)
        // Warm Maps after drawing the login form, never on a push-only app start.
        binding.root.doOnPreDraw { root ->
            root.post {
                if (!isFinishing && !isDestroyed) {
                    MapsInitializer.initialize(applicationContext, MapsInitializer.Renderer.LATEST) { }
                }
            }
        }
        binding.checkBoxKeepSigned.isChecked =
            SupabaseClient.isPersistentSessionsEnabled()

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        // ── Handle email verification deep link ────────────────
        handleEmailVerificationLink(intent)

        // ── Pre-fill email if coming from ForgotPassword or ResetPassword ──
        val prefillEmail = intent.getStringExtra("prefill_email")
        if (!prefillEmail.isNullOrBlank()) {
            binding.editTextEmail.setText(prefillEmail)
            binding.editTextPassword.requestFocus()
        }

        // ── Login ──────────────────────────────────────────────
        binding.buttonLogin.setOnClickListener {
            val email = binding.editTextEmail.text.toString().trim()
            val password = PasswordRules.readSecret(binding.editTextPassword.text)

            if (email.isEmpty() || password.isBlank()) {
                Toast.makeText(this, "Empty fields are not allowed!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            binding.buttonLogin.isEnabled = false
            binding.buttonLogin.setText(R.string.signing_in)
            lifecycleScope.launch {
                try {
                    SupabaseClient.client.auth.awaitInitialization()
                    SupabaseClient.setPersistentSessionsEnabled(binding.checkBoxKeepSigned.isChecked)
                    SupabaseClient.client.auth.signInWith(Email) {
                        this.email = email
                        this.password = password
                    }

                    val user = SupabaseClient.client.auth.currentUserOrNull()

                    if (user?.emailConfirmedAt == null) {
                        SupabaseClient.client.auth.signOut()
                        binding.buttonLogin.isEnabled = true
                        binding.buttonLogin.setText(R.string.login_to_dashboard)
                        MaterialAlertDialogBuilder(
                            this@LoginActivity,
                            R.style.ThemeOverlay_FloodWatch_MaterialAlertDialog
                        )
                            .setTitle("Email Not Verified")
                            .setMessage("Please check your inbox and click the verification link before logging in.")
                            .setPositiveButton("OK", null)
                            .show()
                        return@launch
                    }

                    if (rejectAdminAccount()) return@launch
                    openResidentHome()
                    finish()

                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    binding.buttonLogin.isEnabled = true
                    binding.buttonLogin.setText(R.string.login_to_dashboard)
                    Toast.makeText(
                        this@LoginActivity,
                        when (e.toUiError()) {
                            UiError.OFFLINE -> R.string.error_offline
                            UiError.TIMEOUT -> R.string.error_timeout
                            UiError.SERVER -> R.string.error_server
                            else -> R.string.login_failed
                        },
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        // ── Sign Up ────────────────────────────────────────────
        binding.textViewSignUp.setOnClickListener {
            startActivity(Intent(this, SignupActivity::class.java))
        }

        // ── Forgot Password → navigate to ForgotPasswordActivity ──
        binding.textViewForgot.setOnClickListener {
            val email = binding.editTextEmail.text.toString().trim()
            val intent = Intent(this, ForgotPasswordActivity::class.java).apply {
                if (email.isNotEmpty()) {
                    putExtra("prefill_email", email)
                }
            }
            startActivity(intent)
        }

        // ── Footer Links ───────────────────────────────────────
    }

    override fun onStart() {
        super.onStart()

        val fromLogout = intent.getBooleanExtra("from_logout", false)
        val fromReset = !intent.getStringExtra("prefill_email").isNullOrBlank()
        val fromDeepLink = intent?.data?.host == "verify-email"
        if (fromLogout || fromReset || fromDeepLink) return

        if (restoreJob?.isActive == true) return
        binding.buttonLogin.isEnabled = false
        binding.buttonLogin.setText(R.string.restoring_session)
        restoreJob = lifecycleScope.launch {
            try {
                val auth = SupabaseClient.client.auth
                auth.awaitInitialization()
                val session = auth.currentSessionOrNull()
                if (session?.user?.emailConfirmedAt != null) {
                    if (rejectAdminAccount()) return@launch
                    openResidentHome()
                    finish()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(this@LoginActivity, "Unable to restore your session. Please sign in.", Toast.LENGTH_SHORT).show()
            } finally {
                binding.buttonLogin.isEnabled = true
                binding.buttonLogin.setText(R.string.login_to_dashboard)
            }
        }
    }

    private fun openResidentHome() {
        val home = Intent(this, HomeActivity::class.java)
        // Background FCM supplies string extras to the launcher. Forward only a
        // destination hint, never message contents or identity from an external intent.
        if (intent.getStringExtra(HomeActivity.EXTRA_OPEN_ALERTS) == "true" &&
            intent.getStringExtra("type") in setOf("admin_alert", "report_status", "new_report")
        ) home.putExtra(HomeActivity.EXTRA_OPEN_ALERTS, true)
        startActivity(home)
    }

    override fun onStop() {
        restoreJob?.cancel()
        super.onStop()
    }

    private suspend fun rejectAdminAccount(): Boolean {
        if (!AccountAccess.isBarangayAdmin()) return false
        SupabaseClient.client.auth.signOut()
        binding.buttonLogin.isEnabled = true
        binding.buttonLogin.setText(R.string.login_to_dashboard)
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_FloodWatch_MaterialAlertDialog)
            .setTitle("Admin account")
            .setMessage("This barangay account is for the FloodWatch admin website only. Use a separate resident account for the mobile app.")
            .setPositiveButton("OK", null)
            .show()
        return true
    }

    private fun handleEmailVerificationLink(incomingIntent: Intent?) {
        val data = incomingIntent?.data ?: return
        if (data.scheme != SupabaseClient.AUTH_SCHEME ||
            data.host != SupabaseClient.VERIFY_EMAIL_HOST
        ) return

        // Validate and import the Supabase callback before showing success.
        SupabaseClient.client.handleDeeplinks(incomingIntent) {
            runOnUiThread {
                MaterialAlertDialogBuilder(
                    this,
                    R.style.ThemeOverlay_FloodWatch_MaterialAlertDialog
                )
                    .setTitle("Email Verified!")
                    .setMessage("Your email has been verified. You can now log in to your FloodWatch account.")
                    .setPositiveButton("OK", null)
                    .setCancelable(false)
                    .show()
            }
        }
    }
}
