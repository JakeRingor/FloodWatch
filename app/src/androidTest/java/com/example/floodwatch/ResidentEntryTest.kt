package com.example.floodwatch

import android.app.Activity
import android.os.SystemClock
import android.text.Spanned
import android.text.style.ClickableSpan
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.example.floodwatch.databinding.ActivityForgotPasswordBinding
import com.example.floodwatch.databinding.ActivityLoginBinding
import com.example.floodwatch.databinding.ActivitySignupBinding
import com.example.floodwatch.ui.ForgotPasswordActivity
import com.example.floodwatch.ui.LegalDocumentActivity
import com.example.floodwatch.ui.LoginActivity
import com.example.floodwatch.ui.SignupActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Navigation and rejected forms only. Never submit valid credentials or send email. */
@RunWith(AndroidJUnit4::class)
class ResidentEntryTest {
    private val device = InstrumentationRegistry.getInstrumentation()

    private inline fun <reified T : Activity> screen(
        crossinline ready: (T) -> Boolean = { true },
        crossinline action: (T) -> Unit
    ) {
        val deadline = SystemClock.elapsedRealtime() + 15_000
        while (SystemClock.elapsedRealtime() < deadline) {
            var done = false
            device.runOnMainSync {
                val current = ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED).filterIsInstance<T>().firstOrNull()
                if (current != null && ready(current)) {
                    action(current)
                    done = true
                }
            }
            if (done) return
            SystemClock.sleep(100)
        }
        fail("Screen not ready: " + T::class.java.simpleName)
    }

    @Test
    fun emptyLoginAndRememberCheckbox() {
        ActivityScenario.launch(LoginActivity::class.java).use {
            screen<LoginActivity>({ a -> a.findViewById<TextView>(R.id.buttonLogin).isEnabled }) { a ->
                val login = ActivityLoginBinding.bind(a.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0))
                val original = login.checkBoxKeepSigned.isChecked
                login.checkBoxKeepSigned.performClick()
                assertEquals(!original, login.checkBoxKeepSigned.isChecked)
                login.checkBoxKeepSigned.performClick()
                login.editTextEmail.setText("")
                login.editTextPassword.setText("")
                assertTrue(login.buttonLogin.performClick())
                assertTrue(login.buttonLogin.isEnabled)
                assertFalse(a.isFinishing)
            }
        }
    }

    @Test
    fun forgotPasswordPrefillsEmailRejectsInvalidInputAndReturns() {
        ActivityScenario.launch(LoginActivity::class.java).use {
            screen<LoginActivity> { a ->
                a.findViewById<TextView>(R.id.editTextEmail).text = "sample@example.invalid"
                a.findViewById<TextView>(R.id.textViewForgot).performClick()
            }
            screen<ForgotPasswordActivity> { a ->
                val page = ActivityForgotPasswordBinding.bind(a.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0))
                assertEquals("sample@example.invalid", page.editTextEmail.text.toString())
                for (email in listOf("", "not-an-email")) {
                    page.editTextEmail.setText(email)
                    assertTrue(page.buttonSendReset.performClick())
                    assertTrue(page.buttonSendReset.isEnabled)
                    assertFalse(page.cardSuccess.isShown)
                }
                page.textViewBackToLogin.performClick()
            }
            screen<LoginActivity> { assertFalse(it.isFinishing) }
        }
    }

    @Test
    fun signupValidatesFieldsAndReturnsToLogin() {
        ActivityScenario.launch(LoginActivity::class.java).use {
            screen<LoginActivity> { it.findViewById<TextView>(R.id.textViewSignUp).performClick() }
            screen<SignupActivity> { a ->
                val form = ActivitySignupBinding.bind(a.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0))
                fun rejected(reason: String) {
                    assertTrue(form.buttonSignUp.performClick())
                    assertTrue(reason, form.buttonSignUp.isEnabled)
                    assertFalse(a.isFinishing)
                }
                rejected("Missing fields")
                form.editTextFullName.setText("Sample Resident")
                form.editTextEmail.setText("invalid")
                form.editTextPassword.setText("short")
                form.editTextConfirmPassword.setText("short")
                form.checkBoxTerms.isChecked = true
                rejected("Malformed email")
                form.editTextEmail.setText("sample@example.invalid")
                rejected("Weak password")
                val sample = "Test!" + SystemClock.elapsedRealtime() + "Example1"
                form.editTextPassword.setText(sample)
                rejected("Passwords differ")
                form.checkBoxTerms.isChecked = false
                form.editTextConfirmPassword.setText(sample)
                rejected("Terms not accepted")
                form.textViewLogin.performClick()
            }
            screen<LoginActivity> { assertFalse(it.isFinishing) }
        }
    }

    @Test
    fun bothLegalLinksOpenFromSignupAndReturn() {
        ActivityScenario.launch(SignupActivity::class.java).use {
            for (title in listOf("Terms of Service", "Privacy Policy")) {
                screen<SignupActivity> { a ->
                    val label = a.findViewById<TextView>(R.id.textViewLegalAgreement)
                    val text = label.text as Spanned
                    val start = text.toString().indexOf(title)
                    assertTrue(start >= 0)
                    text.getSpans(start, start + title.length, ClickableSpan::class.java).single().onClick(label)
                }
                screen<LegalDocumentActivity> { a ->
                    assertEquals(title, a.findViewById<androidx.appcompat.widget.Toolbar>(R.id.legalToolbar).title.toString())
                    assertTrue(a.findViewById<TextView>(R.id.legalBody).text.isNotBlank())
                    a.findViewById<TextView>(R.id.legalCloseButton).performClick()
                }
            }
            screen<SignupActivity> { assertFalse(it.isFinishing) }
        }
    }
}
