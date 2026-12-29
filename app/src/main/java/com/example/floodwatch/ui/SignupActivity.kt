package com.example.floodwatch.ui

import com.example.floodwatch.data.SupabaseClient
import com.example.floodwatch.util.UiError
import com.example.floodwatch.util.toUiError
import com.example.floodwatch.R
import com.example.floodwatch.util.PasswordRules

import android.content.Intent
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.TextPaint
import android.util.Patterns
import android.view.View
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.floodwatch.databinding.ActivitySignupBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.exception.AuthRestException
import io.github.jan.supabase.auth.providers.builtin.Email
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant

class SignupActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySignupBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivitySignupBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(
                systemBars.left,
                systemBars.top,
                systemBars.right,
                maxOf(systemBars.bottom, keyboard.bottom)
            )
            insets
        }

        // Keep the lower password fields above the on-screen keyboard.
        binding.editTextConfirmPassword.setOnFocusChangeListener { field, hasFocus ->
            if (hasFocus) {
                field.postDelayed({
                    field.requestRectangleOnScreen(
                        android.graphics.Rect(0, 0, field.width, field.height),
                        true
                    )
                }, 250L)
            }
        }

        setupLegalLinks()

        binding.buttonSignUp.setOnClickListener {
            val email           = binding.editTextEmail.text.toString().trim()
            val password        = PasswordRules.readSecret(binding.editTextPassword.text)
            val confirmPassword = PasswordRules.readSecret(binding.editTextConfirmPassword.text)
            val termsAccepted   = binding.checkBoxTerms.isChecked
            val fullName        = binding.editTextFullName.text.toString().trim()
            val phone           = binding.editTextPhone.text.toString().trim()

            // ── Validation ─────────────────────────────────────────
            if (email.isEmpty() || password.isBlank() || fullName.isEmpty()) {
                Toast.makeText(this, "Please fill in all required fields!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                Toast.makeText(this, "Enter a valid email address.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (!PasswordRules.isValid(password)) {
                Toast.makeText(this, PasswordRules.ERROR_MESSAGE, Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            if (password != confirmPassword) {
                Toast.makeText(this, "Passwords do not match!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (!termsAccepted) {
                Toast.makeText(this, "Please accept the Terms of Service.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            // ── Loading State ──────────────────────────────────────
            binding.buttonSignUp.isEnabled = false
            binding.buttonSignUp.setText(R.string.creating_account)

            lifecycleScope.launch {
                try {
                    val user = SupabaseClient.client.auth.signUpWith(
                        provider = Email,
                        redirectUrl = SupabaseClient.VERIFY_EMAIL_REDIRECT
                    ) {
                        this.email = email
                        this.password = password
                        data = buildJsonObject {
                            put("full_name", fullName)
                            put("phone_number", phone)
                            put("terms_version", LegalPolicy.TERMS_VERSION)
                            put("privacy_version", LegalPolicy.PRIVACY_VERSION)
                            put("legal_accepted_at", Instant.now().toString())
                        }
                    }

                    // Confirmed duplicate signups may return a sanitized user instead
                    // of an error. Only an explicitly empty identity list is evidence;
                    // a missing list or a null result must not imply a duplicate.
                    if (user?.identities?.isEmpty() == true) {
                        showExistingAccountNotice()
                        return@launch
                    }

                    // ── Show Verification Dialog ───────────────────
                    MaterialAlertDialogBuilder(
                        this@SignupActivity,
                        R.style.ThemeOverlay_FloodWatch_MaterialAlertDialog
                    )
                        .setTitle("Verify Your Email")
                        .setMessage("A verification link has been sent to $email.\n\nPlease check your inbox and click the link before logging in.")
                        .setPositiveButton("Go to Login") { _, _ ->
                            startActivity(Intent(this@SignupActivity, LoginActivity::class.java))
                            finish()
                        }
                        .setCancelable(false)
                        .show()

                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    binding.buttonSignUp.isEnabled = true
                    binding.buttonSignUp.setText(R.string.create_account)
                    if (e is AuthRestException &&
                        e.error in setOf("user_already_exists", "email_exists")
                    ) {
                        showExistingAccountNotice()
                        return@launch
                    }
                    val message = when (e.toUiError()) {
                        UiError.OFFLINE -> R.string.error_offline
                        UiError.TIMEOUT -> R.string.error_timeout
                        UiError.SERVER -> R.string.error_server
                        else -> R.string.signup_failed
                    }
                    Toast.makeText(this@SignupActivity, message, Toast.LENGTH_LONG).show()
                }
            }
        }

        binding.textViewLogin.setOnClickListener {
            finish()
        }
    }

    private fun showExistingAccountNotice() {
        binding.buttonSignUp.isEnabled = true
        binding.buttonSignUp.setText(R.string.create_account)
        binding.editTextEmail.error = getString(R.string.signup_account_exists)
        MaterialAlertDialogBuilder(
            this,
            R.style.ThemeOverlay_FloodWatch_MaterialAlertDialog
        )
            .setTitle(R.string.signup_account_exists_title)
            .setMessage(R.string.signup_account_exists)
            .setPositiveButton("Go to Login") { _, _ ->
                startActivity(Intent(this, LoginActivity::class.java))
                finish()
            }
            .setNegativeButton("Try Another Email", null)
            .show()
    }

    private fun setupLegalLinks() {
        val text = "I agree to the Terms of Service and Privacy Policy"
        val styled = SpannableString(text)
        styled.setSpan(
            legalLink { startActivity(LegalDocumentActivity.termsIntent(this)) },
            text.indexOf("Terms of Service"),
            text.indexOf("Terms of Service") + "Terms of Service".length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        styled.setSpan(
            legalLink { startActivity(LegalDocumentActivity.privacyIntent(this)) },
            text.indexOf("Privacy Policy"),
            text.indexOf("Privacy Policy") + "Privacy Policy".length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        binding.textViewLegalAgreement.text = styled
        binding.textViewLegalAgreement.movementMethod = LinkMovementMethod.getInstance()
        binding.textViewLegalAgreement.highlightColor = android.graphics.Color.TRANSPARENT
    }

    private fun legalLink(action: () -> Unit) = object : ClickableSpan() {
        override fun onClick(widget: View) = action()

        override fun updateDrawState(drawState: TextPaint) {
            super.updateDrawState(drawState)
            drawState.color = this@SignupActivity.getColor(R.color.home_dash_accent)
            drawState.isUnderlineText = true
            drawState.isFakeBoldText = true
        }
    }
}
